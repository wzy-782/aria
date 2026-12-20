# Aria 自定义语音资源包指南

Aria 内置了 24 个按角色区分的短语音事件（3 位旅伴 × 8 类提示音），默认全部留空静默，不内置任何第三方音频，也不调用云端 TTS。你可以用标准 Minecraft 资源包放入自己录制或已获授权的 `.ogg` 音频，无需修改模组 JAR。

> **说明**：原版受击音与死亡音已替换为 `SoundEvents.PLAYER_HURT` 与 `SoundEvents.PLAYER_DEATH`，环境闲置音为空（不会发出怪物叫声）。本指南仅覆盖额外的短语音事件 `aria:voice.<角色>.<类别>`。

---

## 1. 目录结构

在 Minecraft 实例的 `resourcepacks/` 下新建一个文件夹（例如 `aria-voice-pack/`），结构如下：

```text
resourcepacks/
└── aria-voice-pack/
    ├── pack.mcmeta
    └── assets/
        └── aria/
            ├── sounds.json
            └── sounds/
                └── voice/
                    ├── aria/
                    │   ├── greet_1.ogg
                    │   ├── greet_2.ogg
                    │   └── ...
                    ├── ember/
                    │   └── ...
                    └── lyra/
                        └── ...
```

你可以只为其中一位角色或少数几个事件放音频；未填入的事件保持 `"sounds": []`（或直接从你的 `sounds.json` 中省略），游戏内会继续保持静默。

---

## 2. `pack.mcmeta` 示例

Minecraft Java Edition `1.21.1` 的资源包格式号为 `34`：

```json
{
  "pack": {
    "pack_format": 34,
    "description": "Aria custom companion voice pack (MC 1.21.1)"
  }
}
```

---

## 3. 音频格式与播放规则

- **格式**：Ogg Vorbis（`.ogg`），文件名仅使用小写英文字母、数字、下划线（`_`）、连字符（`-`）和斜杠（`/`），不要包含空格或中文。
- **声道（重要）**：建议使用**单声道（Mono）**。Minecraft 的 3D 空间衰减只对单声道 `.ogg` 生效；立体声文件会以恒定音量在全距离播放。
- **建议参数**：短促自然（约 0.3–2 秒），采样率 44.1 kHz 或 48 kHz，整体响度适中，无需手动做大音量补偿。
- **声音分类与滑块**：同伴语音通过 `SoundSource.NEUTRAL` 在同伴眼部位置播放，受游戏内「音乐和声音 → 友好生物（Friendly Creatures）」音量滑块控制。
- **音量与音高**：服务端固定以音量 `0.85` 播放，并施加 `0.97`–`1.03` 的轻微随机音高变化；如需微调单条音频，可在 `sounds.json` 中使用对象写法设置 `"volume"` / `"pitch"` / `"weight"`。
- **冷却与静音**（见 `CompanionVoiceDispatcher.java` 与 `CompanionVoiceCue.java`）：
  - 全局冷却：每位同伴 `3.5` 秒。
  - 战斗类共享冷却（`combat_start`、`combat_done`、`hurt`）：`6` 秒。
  - 单类冷却：日常类 `10` 秒，战斗类 `12` 秒。
  - 开启「免打扰」（设置页、`/aria mute` 或在对话中输入 `先别主动说话`）时，短语音提示会一并静音。

---

## 4. 8 类语音事件与当前触发状态

| 类别 | 分类 | 单类冷却 | 当前自动触发时机 |
|---|---|---|---|
| `greet` | 日常 | 10 秒 | 同伴首次生成，或通过 `G` / `/aria summon` 召唤、召回到身边时 |
| `confirm` | 日常 | 10 秒 | 跟随（`FOLLOW`）或停留（`STAY`）指令在服务端实际生效时 |
| `curious` | 日常 | 10 秒 | 已注册，当前版本尚未自动触发（预留；可用 `/playsound` 试听） |
| `alert` | 日常 | 10 秒 | 已注册，当前版本尚未自动触发（预留；可用 `/playsound` 试听） |
| `worried` | 日常 | 10 秒 | 已注册，当前版本尚未自动触发（预留；可用 `/playsound` 试听） |
| `combat_start` | 战斗 | 12 秒 | 同伴进入战斗状态时 |
| `combat_done` | 战斗 | 12 秒 | 同伴结束战斗状态时 |
| `hurt` | 战斗 | 12 秒 | 同伴受到伤害时（与原版玩家受击音分开，仍受冷却限制） |

---

## 5. `assets/aria/sounds.json` 完整 24 键模板

注意：在 `sounds` 数组中填写路径时，**必须带上 `aria:` 命名空间且不要写 `.ogg` 后缀**（例如 `"aria:voice/aria/greet_1"` 对应 `assets/aria/sounds/voice/aria/greet_1.ogg`）。下面给出包含全部 24 个注册键的模板；把你实际放入了 `.ogg` 的条目填进数组即可（多条会随机轮播，也可用 `{"name": "aria:voice/aria/greet_1", "volume": 0.9, "weight": 1}`）。

```json
{
  "voice.aria.greet": { "replace": true, "sounds": [] },
  "voice.aria.curious": { "replace": true, "sounds": [] },
  "voice.aria.confirm": { "replace": true, "sounds": [] },
  "voice.aria.alert": { "replace": true, "sounds": [] },
  "voice.aria.worried": { "replace": true, "sounds": [] },
  "voice.aria.combat_start": { "replace": true, "sounds": [] },
  "voice.aria.combat_done": { "replace": true, "sounds": [] },
  "voice.aria.hurt": { "replace": true, "sounds": [] },
  "voice.ember.greet": { "replace": true, "sounds": [] },
  "voice.ember.curious": { "replace": true, "sounds": [] },
  "voice.ember.confirm": { "replace": true, "sounds": [] },
  "voice.ember.alert": { "replace": true, "sounds": [] },
  "voice.ember.worried": { "replace": true, "sounds": [] },
  "voice.ember.combat_start": { "replace": true, "sounds": [] },
  "voice.ember.combat_done": { "replace": true, "sounds": [] },
  "voice.ember.hurt": { "replace": true, "sounds": [] },
  "voice.lyra.greet": { "replace": true, "sounds": [] },
  "voice.lyra.curious": { "replace": true, "sounds": [] },
  "voice.lyra.confirm": { "replace": true, "sounds": [] },
  "voice.lyra.alert": { "replace": true, "sounds": [] },
  "voice.lyra.worried": { "replace": true, "sounds": [] },
  "voice.lyra.combat_start": { "replace": true, "sounds": [] },
  "voice.lyra.combat_done": { "replace": true, "sounds": [] },
  "voice.lyra.hurt": { "replace": true, "sounds": [] }
}
```

> **提示**：不要在 `"sounds"` 中填写尚未存在的 `.ogg` 路径，否则触发时客户端日志会报找不到音频文件。仅填写已准备好文件的条目，例如：
>
> ```json
> {
>   "voice.aria.greet": {
>     "replace": true,
>     "sounds": [
>       "aria:voice/aria/greet_1",
>       { "name": "aria:voice/aria/greet_2", "volume": 0.9, "weight": 1 }
>     ]
>   }
> }
> ```

---

## 6. 启用与试听

1. 在游戏内打开「选项 → 资源包」，将 `aria-voice-pack` 移到右侧并确认（修改文件后可按 `F3 + T` 重载资源包）。
2. 如需在开启作弊的测试存档里直接试听某一条事件，可执行：

```text
/playsound aria:voice.aria.greet neutral @s
```

（若同时需要字幕，可在对应事件中添加 `"subtitle": "subtitles.aria.voice.aria.greet"`，并在资源包的 `assets/aria/lang/zh_cn.json` 与 `en_us.json` 中提供译文。）

---

## 7. 授权与分发提醒

- 请仅使用你本人原创录制、CC0 或明确允许对应用途的音频素材。
- **切勿**将未获再分发授权的游戏解包语音、其他模组语音、商业声库或未经授权的配音提交到本仓库，或随 Aria 模组 JAR 一同打包分发。
- 仅限个人本地使用的素材，请留在你自己的 `resourcepacks/` 目录中；如需公开分享资源包，请自行确认每条音频的许可证与署名要求。
