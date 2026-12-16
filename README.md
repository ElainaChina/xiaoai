# 小艾 (XiaoAi)

一站式安卓本地 AI 工作平台：聊天、智能体、生图、语音、翻译全部在手机上跑，离线可用、数据不出手机。

本仓库是 [IRIDIS](https://github.com/WWRJ3321/IRIDIS) 3.6.4 的二次开发分支（Apache-2.0），
改名为「小艾」、使用独立包名与签名，作为个人 AI 工作平台维护。上游版权与商标声明见 [NOTICE](NOTICE)。

- 包名：`com.xiaoai.app`（与上游 IRIDIS 可共存安装）
- 版本：1.0.2（versionCode 10002）—— **冻结**：未获项目所有者指示不递增，构建之间靠产物名里的日期+构建号区分
- 签名：自有 keystore，密钥不入库，由 GitHub Actions Secrets 注入

## 功能

| 模块 | 说明 |
|---|---|
| 智能体 | 读写文件、联网搜索、调用 MCP 工具，改动可撤销 |
| 悬浮窗 | 在任意应用里识屏、翻译、随手问 |
| 本地生图 | SD1.5 / SDXL / SD3.5 / FLUX，可叠 LoRA，实时预览 |
| 四套引擎 | llama.cpp、MNN、LiteRT-LM、GenieX，CPU / GPU / NPU 按机型自动选 |
| 局域网 API | 手机变模型服务器，兼容 OpenAI / Ollama |
| 语音与翻译 | 说、听、译，断网可用 |

**还有**：角色卡（SillyTavern V2/V3 + 世界书）、记忆与知识库、模型下载与导入、发热自动降速、桌面小组件、7 种界面语言。

## 安装要求

Android 12+ / arm64，建议骁龙 8 Gen 1 及以上；4B 以上模型建议 12 GB 内存。
悬浮窗需要「显示在其他应用上层」权限，识屏需要开启「小艾 GUI」无障碍服务。

## 构建

CI（推荐，产物自动签名）：

- push 到 `main`，或在 Actions 里手动 `workflow_dispatch`，或在 `v*` 标签上发布
- 产物：`xiaoai-<日期>-<构建号>-full.apk`，同时作为 Actions artifact 上传
- 只换资源（片头视频、图标、assets）时不要走完整构建：手动触发 `patch-asset` workflow，
  它在上一次发布的 APK 上替换单个条目 → `zipalign` → 重新签名，**约 40 秒**出包
- 完整构建带三级缓存（`third_party`/`app/libs`、Gradle、zopfli 压缩结果），第二次起
  zopfli 只重压真正变了的条目
- 构建后会自动跑 `scripts/shrink_apk.py`：把 AGP 存成不压缩的 `classes.dex` 压起来，
  再用 zopfli 重压其余已压缩条目，随后 `zipalign` 对齐、`apksigner` 重新签名。所有条目
  内容逐字节不变（脚本内部有解压校验），下载体积约降 16%。`resources.arsc` 必须保持
  不压缩——targetSdk 30+ 的应用带压缩 arsc 无法安装（需可内存映射）。

本地预检（push 之前跑，几秒出结果，挡掉 arsc 被压、视频掉帧、音轨过轻这类坑）：

```bash
sh scripts/preflight.sh
```

本地构建：

```bash
sh scripts/fetch-deps.sh
cp local.properties.example local.properties   # 填 sdk.dir / ndk.path
cat > keystore.properties <<'EOF'
storeFile=release.jks
storePassword=你的密码
keyAlias=xiaoai
keyPassword=你的密码
EOF
./gradlew assembleFullRelease                   # 仅 llama.cpp 的精简包：assembleLiteRelease
```

JDK 17 · Android SDK 36 · NDK r30（full 版需与预编译 MNN 一致）· CMake。细节见 [docs/BUILD.md](docs/BUILD.md)。

### CI 需要的 Secrets

| 名称 | 内容 |
|---|---|
| `KEYSTORE_B64` | 签名密钥库的 base64（`base64 -w0 release.jks`） |
| `KEYSTORE_PASSWORD` | keystore 口令 |
| `KEY_ALIAS` | 密钥别名 |
| `KEY_PASSWORD` | 密钥口令 |

> 密钥丢失将无法覆盖升级已安装的版本，请离线备份 `.jks` 与口令。

## 隐私

对话、记忆和文件只存本机，禁止云备份。仅在下载模型 / 语音包 / 运行库、智能体联网搜索、
使用你自行添加的远程 MCP 服务、开启本地 API 或检查更新时联网。

## 与上游的差异

- 应用名、桌面图标、开屏字标、关于页为自有品牌；上游 wordmark 与 QQ 群二维码已移除
- 开机动画换成自有视频 `app/src/main/res/raw/splash_intro.mp4`（保持素材原竖屏方向，点击跳过、静音；设置里的开屏开关仍可关掉它）
- App 内标志为单色剪影，按主题文字色着色：浅色模式深蓝、深色模式白色
- 检查更新指向本仓库 Releases，不会把官方 APK 当作「新版本」
- 包名、版本号重新起算，签名独立

待办：`ui/splash/IridisSplash.kt` / `SplashSpec.kt` 是上游的开屏动画，已停用并加 @Deprecated 标注，
确认新开机动画稳定后可以整段删除（连带 `SplashHandoff` 的飞入交接逻辑）。
上游若干「矢量文件内容」快照单测（图标/字标）在 1.0.0 换素材后加了 @Ignore。

## 交流

问题与建议请提 [Issue](https://github.com/ElainaChina/xiaoai/issues)。

## 许可证

[Apache-2.0](LICENSE)，第三方组件见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
「小艾」名称与图标为本站自有，不随 Apache-2.0 授权。
