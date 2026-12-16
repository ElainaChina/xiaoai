#!/bin/sh
# 本地预检：push 之前跑一遍，挡掉那些"等 15 分钟 CI 才发现"的低级错误。
# 纯静态检查，几秒钟跑完，不需要 Android SDK。
#
#   sh scripts/preflight.sh
#
# 检查项对应本项目实际踩过的坑：
#   1. resources.arsc 一定不能被压缩（targetSdk 30+ 带压缩 arsc 直接装不上）
#   2. 片头视频：帧数/帧率/时长没变，音轨还在且电平不是"几乎听不见"
#   3. noCompress 覆盖了所有需要 fd 的媒体/模型文件
#   4. 脚本语法、workflow YAML 可解析
#   5. 没有残留的 IRIDIS 品牌、没有把构建产物塞进仓库

set -u
cd "$(dirname "$0")/.." || exit 1
FAIL=0
WARN=0

ok()   { printf '  \033[32mOK\033[0m   %s\n' "$1"; }
bad()  { printf '  \033[31mFAIL\033[0m %s\n' "$1"; FAIL=$((FAIL + 1)); }
warn() { printf '  \033[33mWARN\033[0m %s\n' "$1"; WARN=$((WARN + 1)); }

echo "== 1. resources.arsc 必须保持不压缩 =="
if grep -q '"resources.arsc"' scripts/shrink_apk.py 2>/dev/null &&
   grep -q 'FORCE_COMPRESS = {[^}]*resources.arsc' scripts/shrink_apk.py 2>/dev/null; then
  bad "shrink_apk.py 的 FORCE_COMPRESS 里又出现 resources.arsc（装不上的）"
else
  ok "shrink 脚本不会压 resources.arsc"
fi
if grep -q 'was_stored' scripts/shrink_apk.py; then
  ok "stored 条目一律不回压（arsc 因此天然保持 stored）"
else
  bad "shrink_apk.py 缺少 'stored 保持 stored' 规则，arsc 可能被压"
fi

echo "== 2. 片头视频 =="
VIDEO=app/src/main/res/raw/splash_intro.mp4
if [ ! -f "$VIDEO" ]; then
  bad "缺少 $VIDEO"
elif command -v ffprobe >/dev/null 2>&1; then
  fps=$(ffprobe -v error -select_streams v:0 -show_entries stream=avg_frame_rate -of csv=p=0 "$VIDEO")
  dur=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$VIDEO")
  nframes=$(ffprobe -v error -count_frames -select_streams v:0 -show_entries stream=nb_read_frames \
            -of csv=p=0 "$VIDEO" 2>/dev/null)
  nframes=${nframes:-0}
  echo "     帧数=$nframes  平均帧率=$fps  时长=${dur}s"
  [ "$nframes" -ge 160 ] || bad "帧数只有 $nframes（原始 169，低于 160 说明编码掉帧了，检查 -vsync cfr）"
  [ "$fps" = "24/1" ] || warn "帧率是 $fps，原始素材是 24/1"
  awk -v d="$dur" 'BEGIN { if (d < 6.9 || d > 7.3) exit 1 }' || bad "时长 ${dur}s 偏离 7.04s"

  has_audio=$(ffprobe -v error -select_streams a -show_entries stream=index -of csv=p=0 "$VIDEO" | head -1)
  if [ -z "$has_audio" ]; then
    bad "没有音轨（片头是要出声的）"
  else
    peak=$(ffmpeg -hide_banner -i "$VIDEO" -af volumedetect -f null - 2>&1 |
           sed -n 's/.*max_volume: \(-\{0,1\}[0-9.]*\) dB.*/\1/p' | head -1)
    echo "     音轨峰值=${peak} dB"
    if [ -n "$peak" ]; then
      awk -v p="$peak" 'BEGIN { exit !(p < -12) }' &&
        bad "音轨峰值 ${peak} dB 太轻（低于 -12 dB 基本听不见，需要 +N dB 归一）" ||
        ok "音轨电平正常"
    fi
  fi
else
  warn "没装 ffprobe，跳过视频检查"
fi

echo "== 3. noCompress 覆盖 =="
for ext in mp4 onnx bin ogg wav; do
  if grep -q "\"$ext\"" app/build.gradle.kts; then ok "$ext 在 noCompress 里"; else bad "$ext 不在 noCompress 里"; fi
done
# 这条曾让 1.0.2 在智能体模式闪退：stored→deflate 后 openRawResourceFd 抛 NotFoundException。
if grep -q "原本 stored" scripts/shrink_apk.py; then ok "shrink_apk.py 有 stored 不回压的兜底断言"; else bad "shrink_apk.py 缺少 stored 兜底断言"; fi
stray=$(find app/src/main -type f \( -name '*.mp4' -o -name '*.onnx' -o -name '*.tflite' \) \
        ! -path '*/raw/*' ! -path '*/assets/*' 2>/dev/null | head -5)
[ -z "$stray" ] || warn "这些媒体/模型文件不在 raw/ 或 assets/ 下，确认加载方式：$stray"

echo "== 4. 脚本与 workflow =="
for f in scripts/shrink_apk.py; do
  python3 -c "import ast,sys; ast.parse(open('$f').read())" 2>/dev/null && ok "$f 语法正常" || bad "$f 语法错误"
done
for f in .github/workflows/*.yml; do
  python3 -c "import sys,yaml; yaml.safe_load(open('$f'))" 2>/dev/null &&
    ok "$(basename "$f") 可解析" || bad "$(basename "$f") YAML 解析失败"
done

echo "== 5. 品牌与产物 =="
leftover=$(grep -rn "IRIDIS" app/src/main/java 2>/dev/null | grep -v "http" | grep -v "WWRJ3321" | head -3)
[ -z "$leftover" ] || warn "源码里还有 IRIDIS 字样：$leftover"
big=$(find . -maxdepth 1 -name '*.apk' -o -maxdepth 1 -name '*.jks' 2>/dev/null | head -3)
[ -z "$big" ] || warn "工作区根目录有产物/密钥（别提交）：$big"

echo
if [ "$FAIL" -eq 0 ]; then
  printf '\033[32m预检通过\033[0m（警告 %s 项）\n' "$WARN"
  exit 0
fi
printf '\033[31m预检失败 %s 项\033[0m，先修再推 CI。\n' "$FAIL"
exit 1
