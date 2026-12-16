# Gate 1 最小样例：战斗与生存行为审计（`combat`）

- **基线仓库与提交**：`/home/wangziyi_google_com/G-Companion/scratch/repo` @ `30363f3fce92d64a106391eed2f660282293e095`
- **参考规范（只读输入）**：`Aria-Module-02-First-Meeting.md`、`Aria-Module-03-Daily-Life.md`、`Aria-Module-04-Relationships.md`、`Aria-Module-06-Art-and-Interaction.md`
- **证据等级声明（严格区分）**：
  - 本 Gate 1 样例基于对 `30363f3` 源码与本地缓存 NeoForge `21.1.268` 字节码的**静态核查（`static_code_gap` / `unimplemented`）**，尚未在 `scratch/repo` 中新增或执行 GameTest；**绝不**将静态审计宣称为实机或 GameTest `observed_fail` / `observed_pass`。
  - 所有战斗、避险、模式保持与死亡/倒地状态机均为纯 Java 1.21.1 本地逻辑，**普通行为云端请求上限为 `0`**，不引入职业、技能树、剧情分支、LLM 战斗决策或情绪拒绝。

---

## 1. 精确代码追踪样例：`CMB-01` — 旅伴死亡后经召回 / `/aria follow` / 切维度静默“复活”为新 UUID 满血实体

### 1.1 规范依据（Documented Requirements）
- **模块 2.4**：重复点击、生成中断、区块卸载、存档重载均不得复制旅伴或重置状态；分别保存选定身份与旅伴当前状态。
- **模块 3.5**：玩家死亡后，仍存活的旅伴随玩家回到重生点，保留自己的物品和生命状态；**不能借玩家死亡复制实体、补满生命或复活已经永久死亡的旅伴**。
- **模块 3.6**：生命归零进入倒地救援；倒地与永久死亡是独立状态；**召回只改变位置时，不应顺带清除倒地**。
- **模块 4.9**：首版休闲/标准模式均在生命归零进入倒地（不直接消失），远程召回、跨维度和玩家重生只迁移旅伴，**保留倒地或休养状态和剩余时间**。

### 1.2 `30363f3` 逐行代码追踪（Static Code Audit）

1. **实体可被杀死，且无 `die()` 拦截或倒地状态机**：
   - `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java:43-55`：`AriaCompanionEntity` 继承 `PathfinderMob`，仅同步并持久化 `DATA_OWNER_UUID`（`OwnerUUID`）、`DATA_MODE`（`CompanionMode`）、`DATA_BUBBLE_TEXT`（`L150-L170`），无任何倒地/休养/死亡状态字段，亦未重写 `die(DamageSource)`。
   - `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java:234-251`：`hurt(DamageSource, float)` 对 `DamageTypeTags.BYPASSES_INVULNERABILITY`（如虚空 `FELL_OUT_OF_WORLD`、`/kill`）直接透传未限伤的 `super.hurt(source, amount)`（`L235-L237`）；对火/熔岩/岩浆块/爆炸/凋零/敌对生物攻击虽限伤 `Math.min(amount, 4.0F)`（`L250`），但每 10 tick 一次 4.0F（8.0 HP/s）远高于 `tick()` 每 40 tick 仅 `heal(1.0F)`（0.5 HP/s，`L205-L208`），持续受击或落入熔岩约 5~6 秒即可归零死亡。
2. **旅伴死亡事件被完全忽略，持久化表留存悬空 UUID**：
   - `mod/src/main/java/com/aria/companion/game/GameEventCapture.java:475-478`：`onLivingDeath(LivingDeathEvent)` 首行判断 `if (!(event.getEntity() instanceof ServerPlayer player)) { return; }`，完全忽略 `AriaCompanionEntity` 死亡。
   - `mod/src/main/java/com/aria/companion/game/AriaWorldData.java:49-52, 173-193`：`AriaWorldData` 仅存 `saveId`、`ownerToCompanion`、`ownerModes`、`bookmarks`，无任何生命/倒地/休养/死亡标记；`clearCompanionUuid()`（`L189-L193`）在整个 `mod/src` 中从未被调用。死亡后 `ownerToCompanion` 仍保留旧（已死）UUID。
3. **存活查询只认 `isAlive()`，将“已死亡”与“未生成/未加载”混为一谈**：
   - `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java:263-293`：`findOrDeduplicateCompanion(MinecraftServer, UUID)` 遍历 `server.getAllLevels()` -> `level.getAllEntities()`，仅收集 `companion.isAlive()`（`L272`）。旅伴死亡后返回 `Optional.empty()`。
   - `mod/src/main/java/com/aria/companion/game/GameEventCapture.java:898-923`：`/aria status` 仅靠 `findOrDeduplicateCompanion(...).isPresent()`（`L907`）输出 `"未召唤"`（`L915`），无法区分已死亡、未召唤或区块卸载。
4. **至少 4 条正常玩法路径直接触发静默“满血复活 + UUID 替换”**：
   - **路径 A（`/aria summon`）**：`GameEventCapture.executeSummon` (`GameEventCapture.java:809-819`, `L815`) -> `AriaCompanionEntity.summonOrRecall(player)`。
   - **路径 B（快捷键 `J` 呼唤）**：`AriaClientKeybinds.onClientTick` (`AriaClientKeybinds.java:52-54`) -> `UxClientHooks.summonOrCallCompanion` (`UxClientHooks.java:135-151`) -> `AriaBridgeService.summonOrCallCompanion` (`AriaBridgeService.java:366-372`) -> `LiveGameThreadBridge.summonOrCallCompanion` (`GameEventCapture.java:1122-1140`, `L1135`) -> `AriaCompanionEntity.summonOrRecall(player)`。
   - **路径 C（`/aria follow`）**：`GameEventCapture.executeFollow` (`GameEventCapture.java:821-835`)：`L827` 调用 `applyAction(player, FOLLOW)` 因实体不存在返回 `false`，`L828-L830` 立即兜底调用 `AriaCompanionEntity.summonOrRecall(player)`。
   - **路径 D（`FOLLOW` 模式下切换维度）**：`GameEventCapture.onPlayerChangedDimension` (`GameEventCapture.java:410-440`, `L437-L439`)：仅检查 `worldData.getCompanionMode(player.getUUID()) == AriaCompanionMode.FOLLOW`，即调用 `AriaCompanionEntity.summonOrRecall(player)`。
   - **共同落点**：`AriaCompanionEntity.summonOrRecall(ServerPlayer)` (`AriaCompanionEntity.java:295-331`) 在 `existingOpt.isEmpty()` 时进入 `L317-L330`：**无条件创建全新 `AriaCompanionEntity`（新随机 UUID、满血 `40.0F`）**，`addFreshEntity(spawned)`（`L328`），并调用 `worldData.setCompanionUuid(ownerUuid, spawned.getUUID())`（`L329`）静默覆盖原记录，返回 `SummonResult(spawned, true)`。
5. **同源对照缺口（玩家死亡重生路径）**：
   - `GameEventCapture.register` (`GameEventCapture.java:186-201`) **未注册 `PlayerEvent.PlayerRespawnEvent`**；`onLivingDeath` (`L475-L523`) 仅记录 `recentChanges` 与旧版事件队列，不做旅伴迁移。玩家死亡重生（尤其跨维度或远距回床）后，存活旅伴滞留原死亡点（`FollowOwnerGoal.canUse` 在 `AriaCompanionEntity.java:469` 对跨维度直接返回 `false`）；一旦原区块卸载，玩家再执行上述路径 A/B/C/D，将因为 `findOrDeduplicateCompanion` 仅扫已加载实体而触发**二次生成（重复旅伴）**，随后旧区块重新加载时由 `enforceDuplicateGuard`（`L213-L231`）强行 `discard()` 其一。

### 1.3 最小隔离验证场景设计（面向无头 `GameTest`）
- **环境**：3×3×3 封闭石质平台（无外界干扰、无云端配置、无 API Key）。
- **步骤**：
  1. 创建测试玩家（`FakePlayerFactory` 或模拟 `ServerPlayer`），调用 `AriaCompanionEntity.summonOrRecall(player)` 生成唯一旅伴 `c1`，记录 `uuid1 = c1.getUUID()`，设置模式为 `FOLLOW`。
  2. 对 `c1` 施加致命伤害（如虚空 `level.damageSources().fellOutOfWorld()` 或循环施加熔岩/敌怪伤害直至 `!c1.isAlive()`）。
  3. 断言死亡瞬间：`!c1.isAlive()`、`findOrDeduplicateCompanion(server, ownerUuid).isEmpty()`、`worldData.getCompanionUuid(ownerUuid)` 仍为 `Optional.of(uuid1)`。
  4. 分别触发：① `AriaCompanionEntity.summonOrRecall(player)`；② `/aria follow` 同等价路径（`applyAction` 返回 `false` 后触发 `summonOrRecall`）。
  5. 观测结果：在 `30363f3` 基线下，预期复现出 `result.newlySpawned() == true`、`result.companion().getUUID() != uuid1`、`result.companion().getHealth() == 40.0F`、`worldData.getCompanionUuid(ownerUuid)` 被静默覆写为新 UUID，且整个流程云端请求数 `== 0`。

---

## 2. 共享矩阵完整验收条目（Gate 1 样例 — 已按 C-FIX-1 拆分缺陷态与未实现态、C-FIX-2 统一双引号）

> **C-FIX-1 拆分说明**：为严格隔离现有缺陷与未实现系统，本样例拆分为两条独立条目：
> - **`CMB-01A`（`static_code_gap`）**：仅验证现有基线中“已登记旅伴死亡或未加载时，`summonOrRecall` / `/aria follow` / 切维不得静默新建满血新 UUID 克隆并覆写 `AriaWorldData.ownerToCompanion`”；
> - **`CMB-01B`（`unimplemented`）**：独立追踪模块 3.6 / 4.9 规划的“生命归零进入持久化倒地与休闲/标准救援状态机”。

### 2.1 结构化表格视图

| 字段 | `CMB-01A`（现有缺陷：`static_code_gap`） | `CMB-01B`（未实现系统：`unimplemented`） |
|---|---|---|
| `case_id` | `CMB-01A` | `CMB-01B` |
| `domain` | `lifecycle` | `lifecycle` |
| `scenario` | 旅伴生命归零后执行召回/follow/切维度不得静默新建满血新 UUID 克隆并覆写 `AriaWorldData` | 旅伴生命归零进入持久化倒地/休养态并执行休闲/标准救援状态机（模块 3.6 / 4.9） |
| `precondition` | 单人世界已存在唯一归属旅伴 `c1`（记录 `uuid1` 且 `AriaWorldData.ownerToCompanion` 已登记），模式为 `FOLLOW` 或 `STAY`；无 API Key / 离线模式；3×3×3 隔离安全平台 | 单人世界存在唯一归属旅伴 `c1`（记录 `uuid1`），已设置休闲或标准救援档位与可选住所坐标（仅 `dimension + x, y, z`）；离线无 API Key |
| `action_trigger` | 对 `c1` 施加致命伤害（虚空或持续火/熔岩/敌怪伤害至 `!c1.isAlive()`）后，依次触发 `/aria summon`（`summonOrRecall`）、`J` 键、`/aria follow` 或 `FOLLOW` 模式下跨维度 | 对 `c1` 施加致命伤害至 `health <= 0`；分别测试：① 玩家靠近持续交互 3 秒施救及中途打断重试；② 无人救援等待 30 秒（休闲）或 2 分钟回住所休养 1 游戏日（标准）；③ 倒地/休养期间触发召回、切维或离线重进 |
| `expected_result` | `AriaWorldData` 与召回链路不得将“已登记但非存活”误判为“从未生成”；`summonOrRecall` / `/aria follow` / 切维不得新建 `newlySpawned=true` 的满血 `40.0F` 实体或以新 UUID 静默覆写 `ownerToCompanion`；全维度实体数不出现克隆增长；全过程云端请求数为 `0` | 生命归零拦截转入持久化倒地态（不永久死亡、不掉落/销毁、免连续伤害并避离危险格）；主动 3 秒施救立刻恢复且中断可重试；无人救援按档位自起或撤回住所坐标（无住所则玩家附近安全回退）；召回/跨维仅迁移位置且保留倒地/休养态与剩余时间；离线暂停计时、卸载不强加载；云端请求数为 `0` |
| `baseline_status` | `static_code_gap` | `unimplemented` |
| `verification_layer` | `gametest` | `gametest` |
| `observables` | `summon_result.newlySpawned == false`; `world_data_canonical_uuid == uuid1`; `entity_count_all_levels <= 1`; `no_silent_full_hp_clone`; `cloud_requests == 0` | `downed_state_persisted == true`; `uuid_unchanged == uuid1`; `rescue_progress_retryable`; `recall_preserves_downed_and_timer`; `chunk_force_loaded == false`; `cloud_requests == 0` |
| `cloud_requests_max` | `0` | `0` |
| `owner` | `combat` | `combat` |
| `repro_ref` | `AriaCompanionEntity.java:234-251,263-331`; `GameEventCapture.java:435-440,475-478,809-835,1122-1140`; `AriaWorldData.java:49-52,180-193` | `AriaCompanionEntity.java:43-55,234-251`（无 `die()` 与倒地态）; `AriaWorldData.java:49-52`（无倒地/休养持久化字段）; `input/Aria-Module-03-Daily-Life.md#3.6`; `input/Aria-Module-04-Relationships.md#4.9` |

### 2.2 标准共享 CSV 样例行（冻结 12 列头 + 统一 `domain` 枚举 + 双引号规范）

```csv
case_id,domain,scenario,precondition,action_trigger,expected_result,baseline_status,verification_layer,observables,cloud_requests_max,owner,repro_ref
CMB-01A,lifecycle,"旅伴生命归零后执行召回/follow/切维度不得静默新建满血新UUID克隆并覆写AriaWorldData","单人世界已存在唯一归属旅伴c1(记录uuid1且AriaWorldData.ownerToCompanion已登记)，模式为FOLLOW或STAY；无API Key离线模式；3x3x3隔离安全平台","对c1施加致命伤害至!c1.isAlive()后，依次触发/aria summon(summonOrRecall)、J键、/aria follow或FOLLOW模式下跨维度","不得将已登记但非存活误判为从未生成；召回/follow/切维不得newlySpawned=true新建满血40.0F实体或以新UUID覆写ownerToCompanion；全维度无克隆；云端请求为0",static_code_gap,gametest,"newlySpawned==false; canonical_uuid==uuid1; entity_count_all_levels<=1; no_silent_full_hp_clone; cloud_requests==0",0,combat,"AriaCompanionEntity.java:234-251,263-331; GameEventCapture.java:435-440,475-478,809-835,1122-1140; AriaWorldData.java:49-52,180-193"
CMB-01B,lifecycle,"旅伴生命归零转入持久化倒地/休养态并执行休闲/标准救援状态机（模块3.6/4.9）","单人世界存在唯一归属旅伴c1(记录uuid1)，已选休闲或标准救援档位与可选住所坐标(仅dimension+x,y,z)；离线无API Key","对c1施加致命伤害至health<=0；分别测试3秒持续交互施救及打断重试、无人救援等待30秒(休闲)或2分钟回住所休养1游戏日(标准)、倒地期召回/切维/离线重进","生命归零转入持久化倒地态不消失不掉物且免连续伤害；主动施救可中断重试；无人救援按档位自起或撤回住所(无住所安全回退)；召回/切维仅改位置保留倒地/休养态与剩余时间；离线暂停计时不强加载区块；云端请求为0",unimplemented,gametest,"downed_state_persisted==true; uuid_unchanged==uuid1; rescue_interrupt_retryable; recall_preserves_downed_and_timer; chunk_force_loaded==false; cloud_requests==0",0,combat,"AriaCompanionEntity.java:43-55,234-251; AriaWorldData.java:49-52; input/Aria-Module-03-Daily-Life.md#3.6; input/Aria-Module-04-Relationships.md#4.9"
```

---

## 3. `30363f3` 战斗与生存能力三态清单（诚实区分：已实现 / 有缺陷 / 未实现）

### 3.1 已实现（Implemented in `30363f3`）
| 能力项 | 真实实现与精确源码证据 | 边界说明 |
|---|---|---|
| 实体类型与基础属性注册 | `AriaEntities.java:20-39`（`aria:companion`, `0.6x1.8`, `eyeHeight=1.62F`）；`AriaCompanionEntity.java:68-74`（`MAX_HEALTH=40.0D`, `MOVEMENT_SPEED=0.32D`, `FOLLOW_RANGE=32.0D`, `KNOCKBACK_RESISTANCE=0.4D`） | 无 `ATTACK_DAMAGE`；40 HP 基准高于玩家 20 HP（与模块 3.6“同一基准”有差异） |
| 基础非战斗 Goal 与模式枚举 | `AriaCompanionMode.java:10-13`（`IDLE`/`FOLLOW`/`STAY`）；`AriaCompanionEntity.java:85-91`（`0:FloatGoal`, `1:FollowOwnerGoal`, `2:LookAtOwnerGoal`, `3:LookAtPlayerGoal`, `4:SafeIdleGoal`） | `targetSelector` 完全为空；`STAY` 模式会阻止 `FollowOwnerGoal` 启动（`L462`） |
| 归属玩家直接/投射物误伤屏蔽（部分） | `AriaCompanionEntity.java:238-241`：`source.getEntity()` UUID 匹配 `ownerUuid` 时 `hurt()` 返回 `false` | 仅覆盖通过 `hurt()` 且 `source.getEntity() == owner` 的伤害；见 3.2 缺陷项 |
| 6 类基础环境伤害免疫与单次伤害上限 | `AriaCompanionEntity.java:242-250`：免疫 `IS_FALL`、`IS_DROWNING`、`IN_WALL`、`CACTUS`、`SWEET_BERRY_BUSH`、`CRAMMING`；其余非 `BYPASSES_INVULNERABILITY` 伤害上限 `4.0F` | 未免疫火/熔岩/岩浆块/爆炸/细雪/凋零/魔法；虚空等无上限 |
| 定时被动回血与基础重复体清理 | `AriaCompanionEntity.java:205-210`：每 40 tick 在 `isAlive()` 时 `heal(1.0F)` 并执行 `enforceDuplicateGuard()`（`L213-L231`） | 战斗中/着火时也无条件自回；去重仅对已加载实体有效 |
| 玩家死亡事件记录（仅日志/旧桥事件） | `GameEventCapture.java:475-523`：`onLivingDeath` 仅处理 `ServerPlayer`，写入 `recentChanges` 并在非纯 Java 模式入队 `death` 事件 | 不执行旅伴随行、保护或状态同步 |
| 本地模式控制 0 云端调用 | `GameEventCapture.java:792-847, 898-923`；`AriaBridgeService.java:280-291, 337-353, 366-372`；`ActionAllowlist.java:36-82` | 纯 Java 模式下本地指令不触发云端请求 |

### 3.2 有缺陷（Defective in `30363f3` — 代码级可复现问题）
| 编号 | 缺陷摘要 | 精确源码与字节码依据 | 游玩影响 |
|---|---|---|---|
| **D-1** | 旅伴死亡后被召回/follow/切维度静默“满血复活”为新 UUID；玩家死亡重生未监听导致旅伴滞留或卸载后重复生成 | `AriaCompanionEntity.java:234-251, 263-331`；`GameEventCapture.java:186-201, 435-440, 475-478, 809-835, 1122-1140`；`AriaWorldData.java:49-52, 189-193` | 破坏“单存档单旅伴身份一致”与“召回不复活/不补满血”，且玩家跨维死亡重生后丢伴/复制 |
| **D-2** | 安全落点校验漏检危险方块 + 无条件回退 `player.position()` + 缺失火/熔岩/岩浆块/细雪/凋零玫瑰避险，旅伴会被传至或困于危险地形直至烧死 | `AriaCompanionEntity.java:375-425`（`isSafeStandPos` 未排除 `magma_block` 脚下、`fire`/`soul_fire`/`wither_rose`/`powder_snow` 脚部，亦未查 `level.isLoaded`；`L408` 兜底返回 `player.position()`；`L301` 召回无 `onGround` 检查）；`hurt()` `L242-L250` 未豁免火/熔岩/岩浆块/爆炸/冰冻/凋零；NeoForge `21.1.268` 字节码已确认 `PowderSnowBlock.getCollisionShape` 在 `CollisionContext.empty()` 返回 `Shapes.empty()` | 在下界/洞穴/雪山召回或 `FollowOwnerGoal` 24 格自动传送后，旅伴站在岩浆块（2.0 HP/s 扣血 vs 0.5 HP/s 回血）或火/熔岩（最高 8.0 HP/s）上原地不动直至死亡 |
| **D-3** | 友方/玩家误伤防护存在间接与状态效果漏洞 + 中立生物误判陷阱 | `AriaCompanionEntity.java:238-241` 仅拦截 `hurt()` 且 `source.getEntity()==owner`：① 未重写 `addEffect`/`canBeAffected`，玩家投掷的喷溅/滞留剧毒或凋零药水经 `ThrownPotion.applySplash` 直接挂 `MobEffectInstance` 绕过 `hurt()`，后续每跳毒/凋零伤害 `source.getEntity()==null` 可正常伤伴；② 红石/发射器 TNT、床/重生锚爆炸、玩家倒熔岩/点火均 `source.getEntity()==null` 可伤伴；③ 未绑定 owner 前（`L79`）玩家可直接伤伴；④ `SnapshotCapture.java:2035` 仅用 `entity instanceof Enemy` 判敌，会将未激怒的 `EnderMan`/`ZombifiedPiglin`/`Piglin`/白天 `Spider` 误判为敌对 | 玩家药水/环境操作仍可误伤旅伴；若未来战斗目标选择沿用 `instanceof Enemy` 将直接违反模块 3.6“不得凭靠近误判中立生物” |
| **D-4** | `STAY` 指令缺少锚点与避险，且显式召回与模式语义分裂；UI 按钮与 `/aria follow` 在实体未加载时行为不一致 | `AriaCompanionEntity.java:73, 85-91, 300-314, 341-349`：`STAY` 无坐标锚点，受敌怪/爆炸击退永久位移且不避险；`summonOrRecall`（`L307, L311`）传送实体到玩家身边却保持 `mode=STAY`；`GameEventCapture.executeFollow`（`L827-L830`）在未加载时会兜底 `summonOrRecall`（有复制风险），而 `AriaBridgeService.issueLocalControl`（`L345-L350`）不召回却仍弹出“好，我跟着你。”气泡 | 等待状态被击退后飘离原位或原地挨打至死；召回后“人来了但还锁在 STAY”；指令与 UI 表现割裂 |

### 3.3 未实现（Unimplemented in `30363f3`）
1. **战斗目标选择与主动/协同/自卫/避战系统**：`targetSelector` 为空（`AriaCompanionEntity.java:85-91`），无 `Attributes.ATTACK_DAMAGE`（`L68-L74`），无“敌对生物已锁定玩家时在第一击前主动介入”、无自卫反击、无中立生物激怒态识别、无目标失效即停、无 4 种战斗偏好切换。
2. **战后恢复原指令**：无战斗子状态栈，无法在战斗结束后自动恢复进入战斗前的 `FOLLOW` / `STAY` / `IDLE` / 回家坐标指令。
3. **倒地（Downed）与休闲/标准救援状态机**：无生命归零转倒地、无 3 秒持续交互施救与中断重试、无休闲模式 30 秒安全自起 / 标准模式 2 分钟回住所（仅维度+坐标）休养 1 游戏日、无无住所安全回退、无离线时间暂停与卸载仅记剩余时长。
4. **血量阈值分段生存行为**：无 70% / 40% / 20% 血量阈值触发的恢复留意、优先脱险与低于 20% 主动求助；无紧急避险优先级（逃离熔岩/火/岩浆块/爆炸/虚空）。
5. **双向误伤之“旅伴 -> 玩家/友方”保护**：因尚未实现任何旅伴攻击能力，伴对玩家/宠物的近战横扫、弹道与范围伤害过滤尚未实现。
6. **玩家死亡重生后存活旅伴自动随行**：未监听 `PlayerEvent.PlayerRespawnEvent`，未实现保留血量与状态随玩家回到重生点。
7. **无任何 `AriaCompanionEntity` 自动化测试**：现有单测 `AriaWorldDataAndGuardTest.java` 仅测 `AriaWorldData` 与枚举转换；现有 `AriaItemRegistryGameTests.java`、`J3ModpackAndVisibilityGameTests.java` 对 `AriaCompanionEntity` 的战斗/受击/落点/死亡覆盖率为 **0**。

---

## 4. Top-3 候选缺陷 / 高风险回归点排序

| 排名 | 候选编号与标题 | 日常游戏影响与严重度 | 最小复现路径（`30363f3`） | 可自动化验证层 | Session A 文件重叠风险 |
|---|---|---|---|---|---|
| **1** | **`CMB-01`：旅伴死亡后经召回 / `/aria follow` / 切维度静默生成新 UUID 满血克隆（含玩家死亡重生无随行链路）** | **极高** — 直接破坏单存档单旅伴身份契约与死亡/倒地持久化边界；玩家正常使用 `J` 键、`/aria follow` 或穿地狱门即可触发 | 见第 1 节：生成旅伴记录 `uuid1` -> 致命伤害至 `!isAlive()` -> 调用 `summonOrRecall` / `executeFollow` / `onPlayerChangedDimension` -> 观察 `newlySpawned==true`、`uuid2 != uuid1`、`HP==40.0` | `gametest`（直接复现）+ `unit_test`（`AriaWorldData` 状态机） | **零重叠**（仅涉 `AriaCompanionEntity`、`AriaWorldData`、`GameEventCapture` 及新增 `AriaCompanionBehaviorGameTests`） |
| **2** | **`CMB-02`：安全落点误判危险方块（岩浆块/火/凋零玫瑰/细雪）与 `player.position()` 无条件兜底，叠加无火/熔岩避险致死** | **极高** — 下界、洞穴、雪原或营地附近每次召回与 24 格自动跟随传送均可能把旅伴送进致命方块，且旅伴原地站立烧死 | 5×5 平台中将玩家前方 2 格设为 `magma_block`（或脚部 `fire`/`wither_rose`/`powder_snow`），调用 `isSafeStandPos` 返回 `true`；或全周布满熔岩后调用 `findSafePositionNear` 回退 `player.position()`；在 `STAY` 或近距 `FOLLOW` 下挂机观察扣血至死亡 | `gametest`（直接复现，100% 确定性） | **零重叠**（仅涉 `AriaCompanionEntity` 及新增 GameTest） |
| **3** | **`CMB-03`：玩家间接/药水误伤绕过 `hurt()` 保护 + `STAY` 无锚点受击击退永久偏移与召回模式语义冲突** | **高** — 战斗中玩家投掷喷溅/滞留剧毒或凋零药水、使用床/锚/红石 TNT 仍会伤害旅伴；`STAY` 被敌怪击退后不归位也不避险，召回时位置改了但仍锁 `STAY` | ① 绑定归属旅伴后由归属玩家投掷喷溅剧毒/凋零药水，观测 `addEffect` 生效且随后扣血；② 置 `STAY` 后由僵尸击退，观测位置漂移且无回位/反击，再调用 `summonOrRecall` 观测坐标变更但 `getCompanionMode()==STAY` | `gametest`（直接复现） | **零重叠**（仅涉 `AriaCompanionEntity`、`GameEventCapture` 及新增 GameTest） |

---

## 5. 待决问题清单（Open Questions — 需 Coordinator / 规格拍板）

以下为当前设计稿与 `30363f3` 基线之间尚未拍板或存在冲突的机制问题，**不擅自扩写职业、技能树、剧情或 LLM 决策**：

1. **首版生命归零后的最小安全契约（倒地 vs 最小非克隆保护）**：
   - 模块 3.6 / 4.9 定稿为“首版休闲/标准模式生命归零进入倒地，不永久死亡”，但 `30363f3` 尚无任何倒地模型/动画/交互救援代码。在本批次最小修复原型中，旅伴死亡（或接近死亡）是应先引入**最小持久化状态拦截**（例如生命归零拦截进入本地 `DOWNED` 状态并持久化到 `AriaWorldData` + 禁止克隆重建，或禁止 `summonOrRecall` 覆写已记录状态），还是仅做最小防误复活状态记录？
2. **显式召回（`/aria summon` / `J` 键）对 `STAY` 模式的语义**：
   - 模块 3.5 写“显式召回可打断等待和家务”，而 `30363f3` `AriaCompanionEntity.java:300-311` 召回后保留 `persistedMode = STAY`（导致移到玩家身边后仍原地锁定）。显式召回是否应将 `STAY` 切换为 `IDLE` 或 `FOLLOW`，还是保持 `STAY` 并更新等待锚点为新坐标？
3. **`STAY` 模式下的受击与避险优先级边界**：
   - 模块 3.5 写“等待：在指定位置附近等候，允许避险”，模块 3.8 写“紧急安全与救援优先”。旅伴处于 `STAY` 时若脚下出现火/岩浆块或遭敌对生物攻击，允许临时短距避险/自卫的最大半径是多少，脱险/脱战后是否必须返回原 `STAY` 锚点坐标？
4. **基础属性基准与被动回血口径冲突**：
   - `30363f3` 为 `MAX_HEALTH = 40.0D` 且每 40 tick 无条件回 1 HP（`AriaCompanionEntity.java:70, 205-208`）；模块 3.6 定稿为“双方基础属性采用同一基准（玩家 20 HP）”、模块 3.1 为脱险/休息/进食恢复。本批次是否保持 `40.0D` 仅修缺陷，还是对齐 `20.0D`？
5. **间接误伤与多玩家场景下的友军定义**：
   - 对于归属玩家触发的负面药水效果（喷溅/滞留剧毒、凋零）、无 owner 归属的爆炸（红石 TNT、床、重生锚）以及多人联机中非 owner 玩家或归属玩家驯服宠物造成的伤害，哪些属于“必须屏蔽的双向误伤”，哪些按正常环境伤害（有避险与上限）处理？
6. **中立生物与主动保护触发的精确判定条件**：
   - 模块 3.6 要求“敌对生物已将玩家选为攻击目标时，在第一击前主动介入；不能只凭靠近就认定中立生物敌对”。后续实装战斗目标选择时，精确判定是否冻结为：`target instanceof Mob m && m.getTarget() == owner`（必要时辅以 `NeutralMob.getPersistentAngerTarget() == owner.getUUID()`），彻底禁用仅凭 `instanceof Enemy` + 距离的误判？
7. **玩家死亡重生后（含跨维度）且旅伴处于 `STAY` 时的行为**：
   - 模块 3.5 写“玩家死亡后，仍存活的旅伴随玩家回到重生点”，但当旅伴明确处于 `STAY`（例如留守在以维度+坐标登记的家中）时，玩家在野外死亡重生是否应保持她留在 `STAY` 处，还是连同 `STAY` 旅伴一并迁移回重生点？
