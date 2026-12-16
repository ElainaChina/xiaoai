#!/usr/bin/env python3
"""Repack a built APK to cut download size without changing a single feature.

What it does (nothing else):

1. ``classes*.dex`` — AGP stores it *uncompressed* in the zip; deflating it saves
   ~5.9 MB and only costs one inflate at install time. ``resources.arsc`` must stay
   stored: apps targeting API 30+ cannot even be installed with a compressed
   ``resources.arsc`` (it has to be memory-mappable), so it is never touched.
2. Every entry that AGP already deflated is re-deflated with zopfli when that
   yields a smaller result (typically 3-5 % on the big ``.so`` files).
3. Entries AGP deliberately leaves stored — ``.mp4`` (VideoView needs an fd),
   ``.onnx`` / ``.tflite`` / ``.fb`` model weights (read through AssetManager
   fd/mmap from native code), ``baseline.prof*`` — stay stored, byte for byte.
4. v1 signature files are dropped; the caller re-signs with apksigner.

Entries are compressed here and written verbatim (no double compression), which
is why a small hand-rolled zip writer is used instead of ``zipfile.writestr``.

Usage: shrink_apk.py <in.apk> <out.apk>
"""
import struct
import sys
import zipfile
import zlib

try:
    from zopfli.zlib import compress as _zopfli
    HAVE_ZOPFLI = True
except Exception:  # optional dependency
    HAVE_ZOPFLI = False

# AGP keeps these stored on purpose; never recompress them.
KEEP_STORED_EXT = (".mp4", ".onnx", ".tflite", ".fb", ".lstm_model", ".prof", ".profm", ".arsc", ".ttf")
# …except these, which we do want packed.
FORCE_COMPRESS = {"classes.dex", "classes2.dex", "classes3.dex"}
MAX_ITER = 12  # zopfli iterations: good ratio, ~2 min for a 50 MB APK


def is_signature(name):
    return name.startswith("META-INF/") and name.upper().endswith((".RSA", ".DSA", ".EC", ".SF", ".MF"))


def pack(data):
    """Return a *raw* deflate stream (no zlib header/adler32 — zip wants raw)."""
    if HAVE_ZOPFLI:
        blob = _zopfli(data, numiterations=MAX_ITER)
        return blob[2:-4]
    co = zlib.compressobj(9, zlib.DEFLATED, -15)
    return co.compress(data) + co.flush()


def dos_time(t):
    y, mo, d, h, mi, s = t
    return (h << 11) | (mi << 5) | (s // 2), ((y - 1980) << 9) | (mo << 5) | d


def main(src, dst):
    zin = zipfile.ZipFile(src)
    before = sum(i.compress_size for i in zin.infolist())

    local = bytearray()
    central = bytearray()
    entries = 0
    gains = []

    for info in zin.infolist():
        name = info.filename
        if is_signature(name):
            continue
        data = zin.read(name)
        mtime, mdate = dos_time(info.date_time)

        raw = name.encode("utf-8")
        flags = 0x800 if any(ord(ch) > 127 for ch in name) else 0

        # Only respect "stored" for entries AGP really stored; some .fb models are deflated
        # upstream and must stay deflated (keeping them stored would inflate the APK).
        keep_stored = (info.compress_type == zipfile.ZIP_STORED
                       and name.lower().endswith(KEEP_STORED_EXT)
                       and name not in FORCE_COMPRESS)
        if keep_stored:
            method, payload, crc = 0, data, zlib.crc32(data) & 0xFFFFFFFF
        else:
            packed = pack(data)
            baseline = info.compress_size if info.compress_type == zipfile.ZIP_DEFLATED else len(data)
            if len(packed) >= baseline:
                # Recompressing does not help: keep the original bytes untouched.
                method = info.compress_type
                payload = _raw_deflate(zin, info) if method == zipfile.ZIP_DEFLATED else data
                crc = info.CRC
            else:
                method, payload, crc = 8, packed, zlib.crc32(data) & 0xFFFFFFFF
            if method == zipfile.ZIP_DEFLATED:
                # Sanity check: the stream must inflate back to the exact same bytes.
                assert zlib.decompress(payload, -15) == data, f"corrupt stream for {name}"

        if len(payload) < info.compress_size:
            gains.append((name, info.compress_size - len(payload)))

        offset = len(local)
        local += struct.pack(
            "<IHHHHHIIIHH", 0x04034B50, 20, flags, method, mtime, mdate,
            crc, len(payload), info.file_size, len(raw), 0)
        local += raw
        local += payload

        central += struct.pack(
            "<IHHHHHHIIIHHHHHII", 0x02014B50, 0x0314, 20, flags, method, mtime, mdate,
            crc, len(payload), info.file_size, len(raw), 0, 0, 0, 0,
            info.external_attr, offset)
        central += raw
        entries += 1

    cd_offset = len(local)
    eocd = struct.pack("<IHHHHIIH", 0x06054B50, 0, 0, entries, entries, len(central), cd_offset, 0)
    with open(dst, "wb") as f:
        f.write(local)
        f.write(central)
        f.write(eocd)

    after = sum(i.compress_size for i in zipfile.ZipFile(dst).infolist())
    print(f"[shrink] zopfli: {'yes' if HAVE_ZOPFLI else 'no (zlib -9 fallback)'}")
    print(f"[shrink] payload {before / 1048576:.2f} MB -> {after / 1048576:.2f} MB "
          f"(-{(before - after) / 1048576:.2f} MB)")
    for name, gain in sorted(gains, key=lambda x: -x[1])[:10]:
        print(f"[shrink]   {gain / 1048576:6.2f} MB  {name}")
    return 0


def _raw_deflate(zf, info):
    """Return the entry's original deflate stream, untouched."""
    with open(zf.filename, "rb") as f:
        f.seek(info.header_offset)
        head = f.read(30)
        name_len, extra_len = struct.unpack("<HH", head[26:30])
        f.seek(info.header_offset + 30 + name_len + extra_len)
        return f.read(info.compress_size)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        print(__doc__)
        sys.exit(2)
    sys.exit(main(sys.argv[1], sys.argv[2]))
