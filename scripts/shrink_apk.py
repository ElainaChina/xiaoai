#!/usr/bin/env python3
"""Repack a built APK to cut download size — or hot-patch a single asset into one.

Default job (no ``--replace-file``):

1. ``classes*.dex`` — AGP stores it *uncompressed* in the zip; deflating it saves
   ~5.9 MB and only costs one inflate at install time. ``resources.arsc`` must stay
   stored: apps targeting API 30+ cannot even be installed with a compressed
   ``resources.arsc`` (it has to be memory-mappable), so it is never touched.
2. Every entry AGP already deflated is re-deflated with the chosen algorithm
   (``--algo zlib`` by default: fast; ``--algo zopfli``: ~0.3 MB more, 10-20× slower).
3. Everything else AGP left stored — ``.mp4`` (MediaPlayer needs an fd), ``.ogg``
   (SoundPool needs an fd), model weights, ``resources.arsc``, ``baseline.prof*``,
   images — stays stored, byte for byte. See [FORCE_COMPRESS] for why.
4. v1 signature files are dropped; the caller re-signs with apksigner.

Hot-patch job (``--replace-file NEW``): swap one entry for new bytes and keep every
other entry as it is — no Gradle, no native build, ~2 minutes end to end.

  shrink_apk.py BASE.apk OUT.apk --replace-file new_splash.mp4 \\
      --match-previous old_splash.mp4        # or --entry res/DS.mp4

Entries are compressed here and written verbatim (no double compression), which is
why a small hand-rolled zip writer is used instead of ``zipfile.writestr``.
"""
import argparse
import hashlib
import os
import struct
import sys
import zipfile
import zlib

try:
    from zopfli.zlib import compress as _zopfli
    HAVE_ZOPFLI = True
except Exception:  # optional dependency
    HAVE_ZOPFLI = False

# The ONE thing we repack: dex. AGP stores it uncompressed, and nothing ever opens it
# as a file descriptor, so deflating it is free money (~6 MB).
FORCE_COMPRESS = {"classes.dex", "classes2.dex", "classes3.dex"}
# Everything else AGP chose to store stays stored, byte for byte. Compressing a stored
# entry looks tempting (a stored zip entry is often a few % bigger) but breaks anything
# that needs a real fd: SoundPool.load(R.raw.x) and MediaPlayer(android.resource://…)
# both go through ResourcesImpl.openRawResourceFd, which throws
# "This file can not be opened as a file descriptor; it is probably compressed"
# for a deflated entry. That shipped as a crash on 1.0.2 (res/MV.ogg, 0x7f0d0002).
# Measured cost of the old, looser rule: ~18 KB of a 42 MB APK — not worth the risk.
MAX_ITER = 12  # zopfli iterations


def is_signature(name):
    return name.startswith("META-INF/") and name.upper().endswith((".RSA", ".DSA", ".EC", ".SF", ".MF"))


def pack(data, algo):
    """Return a *raw* deflate stream (no zlib header/adler32 — zip wants raw)."""
    if algo == "zopfli":
        if not HAVE_ZOPFLI:
            raise SystemExit("[shrink] --algo zopfli 需要 pip install zopfli")
        blob = _zopfli(data, numiterations=MAX_ITER)
        return blob[2:-4]
    co = zlib.compressobj(9, zlib.DEFLATED, -15)
    return co.compress(data) + co.flush()


STATS = {"hit": 0, "miss": 0}


def pack_cached(data, algo, cache_dir):
    """zopfli 很慢但结果只取决于内容，所以按内容哈希缓存压缩结果。

    同一个版本里 .so 这类几 MB 的条目每次构建完全一样，命中缓存后整个重压步骤
    从几分钟掉到几十秒，体积却和全量 zopfli 完全一致。
    """
    if not cache_dir:
        return pack(data, algo)
    key = hashlib.sha256(data).hexdigest()
    path = os.path.join(cache_dir, algo, key[:2], key)
    if os.path.exists(path):
        STATS["hit"] += 1
        with open(path, "rb") as f:
            return f.read()
    STATS["miss"] += 1
    blob = pack(data, algo)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(blob)
    return blob


def dos_time(t):
    y, mo, d, h, mi, s = t
    return (h << 11) | (mi << 5) | (s // 2), ((y - 1980) << 9) | (mo << 5) | d


def resolve_target(zin, entry, prev_file):
    """Figure out which APK entry a hot patch should overwrite."""
    names = [i.filename for i in zin.infolist()]
    if entry:
        if entry not in names:
            raise SystemExit(f"[shrink] 包里没有条目 {entry}；可用条目示例：{names[:5]}…")
        return entry
    if not prev_file:
        raise SystemExit("[shrink] --replace-file 需要同时给 --entry 或 --match-previous")
    prev = prev_file.read()
    hits = [i.filename for i in zin.infolist()
            if i.file_size == len(prev) and not is_signature(i.filename) and zin.read(i.filename) == prev]
    if len(hits) != 1:
        raise SystemExit(f"[shrink] 按旧内容匹配到 {len(hits)} 个条目 {hits}；请改用 --entry 指定")
    return hits[0]


def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("src")
    ap.add_argument("dst")
    ap.add_argument("--algo", choices=("zlib", "zopfli"), default="zlib")
    ap.add_argument("--cache-dir", help="压缩结果缓存目录（按内容哈希），CI 里挂在 cache 上")
    ap.add_argument("--replace-file", help="用这个文件的内容替换某个条目")
    ap.add_argument("--match-previous", help="旧版本的同名文件，用来定位要替换的条目")
    ap.add_argument("--entry", help="APK 内条目名，直接指定要替换的条目")
    a = ap.parse_args(argv)

    zin = zipfile.ZipFile(a.src)
    before = sum(i.compress_size for i in zin.infolist())

    target = None
    new_bytes = None
    if a.replace_file:
        target = resolve_target(zin, a.entry, open(a.match_previous, "rb") if a.match_previous else None)
        new_bytes = open(a.replace_file, "rb").read()
        print(f"[shrink] hot patch: {target} <- {a.replace_file} "
              f"({zin.getinfo(target).file_size} -> {len(new_bytes)} bytes)")

    local = bytearray()
    central = bytearray()
    entries = 0
    gains = []

    for info in zin.infolist():
        name = info.filename
        if is_signature(name):
            continue
        mtime, mdate = dos_time(info.date_time)
        raw = name.encode("utf-8")
        flags = 0x800 if any(ord(ch) > 127 for ch in name) else 0

        if name == target:
            data = new_bytes
            crc = zlib.crc32(data) & 0xFFFFFFFF
            if zipfile.ZipFile(a.src).getinfo(name).compress_type == zipfile.ZIP_STORED and name not in FORCE_COMPRESS:
                # Same rule for hot patches: a stored entry stays stored (SoundPool / MediaPlayer).
                method, payload = 0, data
            else:
                method = 8
                payload = pack_cached(data, a.algo, a.cache_dir)
                assert zlib.decompress(payload, -15) == data, f"corrupt stream for {name}"
        else:
            data = zin.read(name)
            # A stored entry stays stored unless it is one we deliberately repack (dex).
            keep_stored = (info.compress_type == zipfile.ZIP_STORED
                           and name not in FORCE_COMPRESS)
            if keep_stored:
                method, payload, crc = 0, data, info.CRC
            else:
                packed = pack_cached(data, a.algo, a.cache_dir)
                baseline = info.compress_size if info.compress_type == zipfile.ZIP_DEFLATED else len(data)
                if len(packed) >= baseline:
                    method = info.compress_type
                    payload = _raw_deflate(zin, info) if method == zipfile.ZIP_DEFLATED else data
                    crc = info.CRC
                else:
                    method, payload, crc = 8, packed, zlib.crc32(data) & 0xFFFFFFFF
                if method == zipfile.ZIP_DEFLATED:
                    assert zlib.decompress(payload, -15) == data, f"corrupt stream for {name}"

        if len(payload) < info.compress_size:
            gains.append((name, info.compress_size - len(payload)))

        offset = len(local)
        local += struct.pack(
            "<IHHHHHIIIHH", 0x04034B50, 20, flags, method, mtime, mdate,
            crc, len(payload), len(data), len(raw), 0)
        local += raw
        local += payload

        central += struct.pack(
            "<IHHHHHHIIIHHHHHII", 0x02014B50, 0x0314, 20, flags, method, mtime, mdate,
            crc, len(payload), len(data), len(raw), 0, 0, 0, 0,
            info.external_attr, offset)
        central += raw
        entries += 1

    cd_offset = len(local)
    eocd = struct.pack("<IHHHHIIH", 0x06054B50, 0, 0, entries, entries, len(central), cd_offset, 0)
    with open(a.dst, "wb") as f:
        f.write(local)
        f.write(central)
        f.write(eocd)

    after = sum(i.compress_size for i in zipfile.ZipFile(a.dst).infolist())

    # Hard guard for the 1.0.2 crash: an entry that arrived stored must still be stored,
    # or openRawResourceFd() (SoundPool / MediaPlayer) throws at runtime.
    out = zipfile.ZipFile(a.dst)
    was_stored = {i.filename for i in zin.infolist() if i.compress_type == zipfile.ZIP_STORED}
    broke = [i.filename for i in out.infolist()
             if i.compress_type != zipfile.ZIP_STORED and i.filename in was_stored
             and i.filename not in FORCE_COMPRESS]
    if broke:
        raise SystemExit("[shrink] FATAL: 原本 stored 的条目被压缩，运行时 openRawResourceFd 会崩: "
                         + ", ".join(broke[:8]))
    if a.cache_dir:
        print(f"[shrink] cache: {STATS['hit']} hit / {STATS['miss']} miss")
    print(f"[shrink] algo={a.algo}  payload {before / 1048576:.2f} MB -> {after / 1048576:.2f} MB "
          f"(-{(before - after) / 1048576:.2f} MB)")
    for name, gain in sorted(gains, key=lambda x: -x[1])[:6]:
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
    sys.exit(main(sys.argv[1:]))
