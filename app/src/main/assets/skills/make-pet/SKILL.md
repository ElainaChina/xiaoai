---
name: make-pet
description: 把一张立绘、GIF 或一套表情包做成桌宠（宠物包），装到小艾的桌宠上
---
# 让 AI 做一只宠物

目标：用户在聊天里说「给我做一只桌宠」，你在工作区里拼出一个**宠物包文件夹**，
用 `install_pet` 装上，用户的桌宠立刻换成新形象。

## 宠物包长什么样

```
pets/<id>/
  pack.json
  frames/
    idle_0.png      ← 待机帧（最要紧，其余都可以没有）
    idle_1.png
    tap_0.png       ← 被点一下（可选）
```

`pack.json`（格式 4，按「片段 clip」组织；一段播完才算结束）：

```json
{
  "format": 4,
  "id": "my_pet",
  "name": "我的宠物",
  "version": "1.0.0",
  "author": "用户",
  "license": "个人使用",
  "size": 112,
  "clips": {
    "idle": { "ms": 3000, "loop": true,  "frames": ["frames/idle_0.png", "frames/idle_1.png"] },
    "tap":  { "ms": 800,  "loop": false, "frames": ["frames/tap_0.png", "frames/tap_1.png"] }
  },
  "pools": {
    "idle": ["idle"],
    "clicks": ["tap"],
    "weights": { "idle": 10, "turn": 5, "random": 85 }
  }
}
```

规则：
- `id` 只能用小写字母、数字、`_`、`-`，1–40 位；同一个 id 会覆盖旧包。
- 帧图用 **PNG（透明底）或 WebP**，高度 240–320 px 最清楚，单包不超过 40 MB。
- **`fps` 是这套帧的真实帧率（格式 4 起必填）**：24 帧/秒就写 `24`，12 帧写 `12`。
  引擎按它算每帧间隔，写错了画面就快或慢；实测最舒服的是 12–24。
- `ms` 是一段播多久（毫秒），`fps` 没写时才用它除帧数兜底。`loop: true` 一直循环（待机、睡觉），`false` 播一遍就回待机。
- 只要有一个 `idle` 片段就能用（单帧静态宠物也合法）；`pools` 里没写的场合，引擎自己跳过。
- **推荐写法（格式 3）：给每个片段标 `type` / `mode` / `phase`，引擎按「动作 + 状态 + 段」取素材。**
  - `type`：`default`（呼吸，必填一条，`loop: true`）、`idel`（空闲小动作）、`state1`/`state2`（另外两套待机）、
    `move`（走动）、`touch_head`（摸头）、`touch_body`（戳）、`raised_static`（被拎起）、`impact`（撞墙落地）、
    `sleep`、`work`、`say`（说话）、`happy`（开心）、`sad`（难过）。
  - `mode`：`normal` / `busy` / `error`。同一动作可以给忙、出错各画一套，没画就自动用 `normal`。
  - `phase`：`single`（一段完）或 `start` / `loop` / `end`（开始 → 循环 → 结束）。
  - 权重写在 `pools.weights`：`{"default":30,"idel":32,"state1":8,"state2":8,"move":16}`。
    `default` 是「什么都不做，继续呼吸」，调大它就变安静。
- 不写 `type` 的老格式（v2 池子）仍然能用：`turn`、`clicks`、`drag`、`impacts`、`whisper`、`random`、
  `sleep`、`workStatus` 这些池子照旧生效，缺的类别会自动退回池子。
- `lines` 可以写台词：`{"whisper": ["…"], "dream": ["…"], "status": {"working": "…"}}`。
- 旧格式（`format: 1` 的 `states` + `fps`）仍然能装，会自动折成循环片段。
- `size` 是屏幕上的高度（dp），48–240。

## 怎么做

1. 先问清楚：想做成什么样？（角色、配色、有没有现成的图）
2. 有现成图：让用户把图放进工作区（`Download/小艾/...`），或直接用生图工具画。
   - 要透明底：生图时带透明参数；拿不到透明底也能用，只是四周会有底色方块。
3. 单帧 → 直接当 `frames/idle_0.png`。「呼吸」：同一张图缩放出 3 帧（1.0 / 0.98 / 1.0），
   把 `ms` 写成 3000、`loop: true`，就是慢呼吸——别做成 1 秒一循环，那样很鬼畜。
4. 写 `pack.json`（用 `write_file`，`format` 写 4、每段带上 `fps`），把图放进 `frames/`。
5. 调 `install_pet(path="pets/<id>")`。装好后告诉用户：已经换上了，去「工具箱 › 桌宠」能改大小或换回来。

## 不要做的事

- 不做养成（饥饿、好感、等级）——桌宠是状态指示灯 + 小玩伴，不是养成游戏。
- 不让宠物主动找人聊天；碎碎念是引擎按周期从 `lines.whisper` 里抽一句，不用你写逻辑。
- 一段别堆太多帧：12fps 的 1.5–2 秒（约 20–24 帧）就够，24fps 也别超过 2.5 秒——再多只占空间。
- 帧率要跟帧数对得上：只有 6 帧却写 `fps: 24`，0.25 秒播完，看起来像抽风；要么补帧，要么把 fps 降下来。
- 不要自己编造作者和版权；用了别人的图就照实写进 `author` / `license`。
