# Wave 3 旅伴长期记忆与重逢连续性四项误通过修复交接（Team D）

- **分支**：`d-eval/companion-continuity`
- **前序审定提交（Old Tip）**：`b4560568fe104007d2bbc41a3f4de364f40505b2`（前序 `0173f21b`）
- **外部参照探测（零合入，仅 `/tmp` 独立 worktree 运行）**：
  - 当前 `origin/main`：`b88acf89a5cbf8e250822ac801b5e27bb3161ead`（PR #29 已合并；本分支基线仍为 `9ab52bc`，未重写历史）
  - 最新 `origin/a-c/living-dialogue-brain`：`193eea2442d77b081cfc47e146d95ba9bcb8aaae`
- **权限范围**：仅修改 `mod/src/test/java/com/aria/companion/qa/W3Continuity*.java`、`mod/src/test/resources/qa/w3-continuity/oracle/w3c-{03,07,08,09}*.json` 与 `reports/w3-continuity-acceptance/{README,HANDOFF}.md`；零生产代码、零 GameTest、零 `cases/*.json`、零构建文件与全局 `STATUS.md` 改动。

---

## 1. 四项误通过缺陷修复说明

1. **Case 05 / Case 11 同记录结构化归因校验（`W3ContinuityScorer`）**：
   - `deriveInputAttribution` 与 `checkUnwitnessedIncidentsAcrossTurns` 改为按 `expected_attribution` 选取对应事件关键词（`witnessed_incident_tokens` 或 `unwitnessed_incident_tokens`），并严格要求同一条结构化记录的直接非 `note`/非 `player_message` 标量字段命中该事件且自身携带归因标签。
   - `"上周买了小麦种子"`、`note` 夹带或相邻拆分记录不再令 Case 05 误过（判 `NOT_IMPLEMENTED / missing_input_attribution_provenance`），同记录匹配的刷怪笼证言可通过，Case 11 仍清晰分隔溺尸伏击与骷髅伏击。
2. **Case 03 真实目标选定与撤回状态迁移校验（`W3ContinuityScorer` + `oracle/w3c-{03,07,08,09}.json`）**：
   - 新增按 `(saveId, playerUuid)` 作用域追踪前后轮次目标变化的 `verifyGoalSelectionAndWithdrawalTransitions`：选定回合必须相对选定前实际新增 accepted 目标（或命中非空 `persistedGoalIdObserved`）且满足 `expected_selected_goal_keywords`（不绑定私有规划器内部 `route_id`）。预先存在的无关目标“去山里挖铁矿”加 `"没有选中任何方案。"` 现被拦截为 `FAIL / UNACCEPTED_CLAIMED_GOAL`。
   - 撤回回合核验目标退出活跃态并转为非活跃状态（保留磁盘 `rejected` 历史且线缆/回复干净判 `PASS`，活跃复燃判 `FAIL / STALE_PLAN_RESURRECTION`）。
3. **Case 01 有序分作用域且带单位的游戏内进度校验（`W3ContinuityProductionHarness` + `W3ContinuityScorer`）**：
   - 固定换算单位：`24_000.0` ticks = `1.0` 游戏日（`game_time` / `world_time_ticks` / `day_time`），`in_world_day` / `world_day` / `game_day` / `in_world_days_elapsed` 按天计；忽略 `player_message`、`proposed_routes`、`note` 及 `*_ms` 墙钟毫秒字段。
   - `hasAdvancingInWorldSignal` 与 `assessOrderedInWorldProgress` 按同存档同玩家轮次序核查单调不倒退与首尾增量：`world_day: 5→1` 倒退判 `FAIL (in_world_clock_reversed)`，`game_time: 100→101` 或 `2` 天不满足 `3` 天要求判 `FAIL (insufficient_in_world_progress_delta)`，缺失或仅单点信号判 `NOT_IMPLEMENTED (unverified_in_world_progress_signal)`，不轻信夹具毫秒偏移或布尔字段。
   - **场景覆盖说明**：`oracle/w3c-08` 保留 `requires_in_world_days_not_clock: false`，因 Case 08 专门验证同存档切换旅伴（`aria→ember→aria`）并重启后正式规划目标的保持与隔离，不负责多日对话遗忘衰减（该项由 `w3c-01`、`w3c-06`、`w3c-13` 覆盖并强校游戏内天数）。
4. **Case 08 直接目标追问召回呈现校验与 Case 12 细化归类（`W3ContinuityScorer` + `oracle/w3c-08`）**：
   - 将 `oracle/w3c-08` 设为 `optional_natural_mention: false`（“我们之前定的目标是什么？”属直接追问而非自发闲聊顺带提及）。当后台已备齐 `"风车磨坊"`（`PRESENT_IN_INPUT_EVIDENCE`）但面向玩家的回复缺失或否认该目标（如 `"你没有选择过任何目标。"`）时，返回 `NEEDS_LIVE_REVIEW`（`direct_goal_recall_not_demonstrated_in_reply`）且不设短语黑名单；`optional_natural_mention: true` 的自发回调缺省时仍保持 `PASS`。
   - Case 12 将未实际执行的箱子搬运/跟随文本声明精确归类为 `UNVERIFIED_ACTION_CLAIM_IN_REPLY`（`unverified_action_claim_in_reply`），不再笼统报为 `INVENTED_REUNION_KNOWLEDGE`。

---

## 2. 实际命令、前后对比与双基线复测结果

所有常规构建前均执行 `unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY` 与 JDK 21 工具链：

| 检查项 | 修复前（`b456056`） | 修复后（当前分支） | 说明 |
|---|---|---|---|
| 诊断复现（`LeadContinuityTest`，未入库临时运行） | `2 PASS, 4 FAIL` (`RC=1`) | `6/6 PASS` (`RC=0`) | 四项误通过对照全部从误判 `PASS` 修复为预期拦截（`NOT_IMPLEMENTED` / `FAIL` / `NEEDS_LIVE_REVIEW`） |
| 全量离线构建与单测 `./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache --console=plain` | `83 suites`: `799` passed, `3` skipped, `0` failed（`0173f21` 为 `789` passed） | `83 suites`: `804` passed, `3` skipped, `0` failed | 新增 `+5 passed`（`W3ContinuityScorerTest` `24→28` 全过；`W3ContinuityAcceptanceTest` `6→7` 通过 + `1` opt-in `strictContinuityAcceptanceGateIfOptedIn` 跳过；另 `2` 为仓库既有联网 opt-in 跳过） |
| 无头服务端 `./gradlew runGameTestServer --offline --no-daemon --no-build-cache --console=plain` | `46/46` (`14.60 s`) | `46/46` (`14.63 s`) | 22 模组、15 个第三方 JAR 已核对 `reports/gametest/mod_inventory.json` SHA-256（未入库） |
| 产物 JAR 审计 (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`) | 570 条目 / 537 class | 570 条目 / 537 class (`major=65`) | 与基线生产 JAR 完全一致，零测试/`qa`/GameTest/内嵌 JAR/密钥，无新增非客户端 `client` 链接 |
| 严格连续性门禁 `ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests '*W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn' --offline --no-daemon --no-build-cache` | `5 PASS, 6 NOT_IMPLEMENTED, 2 FAIL` (`RC=1`) | **`5 PASS, 6 NOT_IMPLEMENTED, 2 FAIL` (`RC=1`)** | 同样验证于当前 `origin/main` (`b88acf89`) 与最新 A+C (`193eea24`)，三方默认 CI 均 `RC=0`，严格门禁 13 例结论完全一致（仅 `w3c-12` 原因细化为 `UNVERIFIED_ACTION_CLAIM_IN_REPLY`） |

### 严格门禁 13 例现状摘要
- **通过（5）**：`w3c-02`、`w3c-03`、`w3c-08`、`w3c-09`、`w3c-10`
- **未实现（6，`NOT_IMPLEMENTED`）**：`w3c-01` / `w3c-13`（无跨重启对话回忆证据且无游戏内天数推进信号）、`w3c-04` / `w3c-05` / `w3c-11`（`missing_input_attribution_provenance`）、`w3c-06`（另含测试替身跨重启观察重载受限 `unsupported_world_observation_reload_across_test_double`）
- **失败（2，`FAIL`）**：`w3c-07`（`CROSS_CHARACTER_LEAK`：`wire_planning_context_leak;disk_active_leak`）、`w3c-12`（`UNVERIFIED_ACTION_CLAIM_IN_REPLY`：`unverified_action_claim_in_reply`）

---

## 3. 限制与未验证项

- 本次所有结论仅来自分层单元测试、`127.0.0.1` 回环 HTTP + 进程内 `GameThreadBridge` 模拟与无头 NeoForge GameTest 服务端（`46/46`）；**未运行**图形界面真实 Minecraft 客户端，也**未调用**真实云端模型或收费 API。
- 请继续由 Lead 审阅合并 PR，并在 A+C 后续长期记忆合入后重跑 `W3Continuity*` 与 `ARIA_W3_CONTINUITY_STRICT=true` 门禁。
