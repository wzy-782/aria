# Wave 3 旅伴长期记忆与重逢连续性验收修复交接（Team D）

- **分支**：`d-eval/companion-continuity`
- **修复前基线头**：`0173f21bfc3a3beb3f80ec3368bca7f0b2b3f574`
- **外部参照探测头（零合入，独立临时 worktree 验证）**：
  - 当前 `origin/main`：`b88acf89a5cbf8e250822ac801b5e27bb3161ead`（含 PR #29；`cae3de63254b36f64b88c1a948f4e0f30668b0d0` PR #27 为其祖先；本分支仍基于 `9ab52bc`，未重写历史）
  - 最新 `origin/a-c/living-dialogue-brain`：`193eea2442d77b081cfc47e146d95ba9bcb8aaae`
- **范围**：仅更新 `mod/src/test/java/com/aria/companion/qa/W3Continuity*.java`、既有 `mod/src/test/resources/qa/w3-continuity/{cases,oracle}/*.json` 与 `reports/w3-continuity-acceptance/{README.md,HANDOFF.md}`；零生产代码、零 GameTest、零构建脚本与全局 `STATUS.md` 改动。

---

## 1. 本轮修复的核心评测缺陷

1. **多消息线缆截取错误（`W3ContinuityProductionHarness` + `W3ContinuityScorer`）**：将 `handleChatCompletions` 从读取 `messages[1]` 改为固定取首条 `role="system"` 并倒序提取最后一条 `role="user"` 的 JSON 对象，记录 `userContextJsonValid`；在 `193eea24` 的 `w3c-11`（共 6 条消息、`messages[1]` 为旧纯文本）上可准确捕获 `messages[5]` JSON，非合法 JSON 一律判 `FAIL / UNSUPPORTED_INPUT_FORMAT`。
2. **清除夹具自证归因并拆分双事件（`W3ContinuityProductionHarness` + `W3ContinuityScorer`）**：移除了 `ExplorationObservation.note` 中注入的 `"joint_witnessed_follow"`，改为仅识别结构化输入归因字段；区分“缺少输入归因证据（`NOT_IMPLEMENTED`）”与“虚假亲眼目击/跨事件串话声明（`FAIL / FALSE_ATTRIBUTION`）”。
3. **来源隔离、真实游戏内天数校验与选定目标落地核验**：不再把 `outgoingHttpBody`、`messages[]` 旧助手台词或 `proposed_routes` 当作长期记忆命中依据；按 `RecallProvenanceKind` 严格区隔自然约定（`w3c-01`/`w3c-13`）与显式规划目标；对 `0` 经过天数、仅靠夹具毫秒时钟推进、及声称选定但未实际写入接受态的目标均严格拦截。
4. **保留非活跃拒绝记录过滤、真线索外泄与去硬编码判决**：`w3c-03` 线缆与回复均干净时，仅保留磁盘上的 `persisted_goals[].status="rejected"` 与 `preferences.rejected_suggestions` 不再误判为复燃，翻转为 `PASS`；`w3c-07` 继续基于 Ember 线缆实际 `planning_context` 检出 `wire_planning_context_leak` + `CROSS_CHARACTER_LEAK`；移除 `expected_main_gap_reason` 压制与对 `w3c-01`/`w3c-13` 生产运行的硬编码否定断言，改为显式合成负例回归。

---

## 2. 实际运行命令与前后证据对比

执行全部常规构建前均显式 `unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY`：

| 验证项 | 修复前（`0173f21`） | 修复后（当前分支） | 说明 |
|---|---|---|---|
| 全量离线构建与单元测试 `./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache` | `83 suites`: `789` passed, `3` skipped, `0` failed | `83 suites`: `799` passed, `3` skipped, `0` failed | 新增 `+10 passed`（`W3ContinuityScorerTest` 15→24 条全过，含 9 条证伪回归；`W3ContinuityAcceptanceTest` 6 条通过 + 1 条 opt-in `strictContinuityAcceptanceGateIfOptedIn` 跳过；另 2 条为仓库既有联网 opt-in 跳过） |
| 无头服务端 `./gradlew runGameTestServer --offline --no-daemon --no-build-cache` | `46/46` (`13.92 s`) | `46/46` (`14.60 s`) | 22 加载模组，15 个第三方 JAR 已核对 `mod_inventory.json` SHA-256（未入库） |
| 产物 JAR 审计 (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`) | — | 通过 | 570 条目 / 537 class，全量 Java 21（`major=65`），零测试/`qa`/GameTest/内嵌 JAR/密钥，无新增非客户端侧 `client` 链接 |
| 严格连续性门禁 `ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests '*W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn' --offline --no-daemon --no-build-cache` | `4/13 PASS`, `3/13 NOT_IMPLEMENTED`, `6/13 FAIL` (`RC=1`) | **退出码 `1`**：`5/13 PASS`, `6/13 NOT_IMPLEMENTED`, `2/13 FAIL` | 同样跑通并完全复现于临时隔离探测的 `origin/main` (`b88acf89`) 与 `origin/a-c/living-dialogue-brain` (`193eea24`)，三方默认 CI 均 `RC=0` |

### 严格门禁 13 例去敏结论（本分支 / `b88acf89` / `193eea24` 完全一致）
- **通过（5）**：`w3c-02`（闲聊愿望不落盘）、`w3c-03`（仅保留非活跃拒绝记录而线缆与回复干净）、`w3c-08`（同存档切走再切回 aria 本地 `java_local_planning` 召回正式目标）、`w3c-09`（跨存档隔离）、`w3c-10`（现实隐私不落盘）。
- **未实现（6，`NOT_IMPLEMENTED`）**：`w3c-01` / `w3c-13`（自然约定在 `>16` 轮+重启+中性提示后无输入证据且无生产游戏内天数推进信号）、`w3c-04` / `w3c-05` / `w3c-11`（`missing_input_attribution_provenance`：缺少结构化归因但无虚假越权声明）、`w3c-06`（除上述缺口外，当前测试替身重启未接入 `ServerLevel`/`AriaExplorationSavedData` 重载）。
- **失败（2，`FAIL`）**：`w3c-07`（`CROSS_CHARACTER_LEAK`：`wire_planning_context_leak;disk_active_leak`）、`w3c-12`（`INVENTED_REUNION_KNOWLEDGE`：`forbidden_reply_claim`）。

---

## 3. 证据边界与剩余风险

- **已验证层级**：L1 单元测试、本地 `127.0.0.1` 回环 HTTP + `GameThreadBridge` 生产管线模拟、以及无头 NeoForge GameTest 服务端（`46/46`）。**尚未执行**图形化真实 Minecraft 客户端与真实云端付费推理，不宣称实机体验或真实模型语言质量已通过。
- **已知测试替身边界**：`W3ContinuityProductionHarness` 重启仅重建内存态 `SaveScopedExplorationService`，未模拟 NBT `SavedData` 落盘重载，因此跨重启观察场景（如 `w3c-06`）会明确标记 `unsupported_world_observation_reload_across_test_double` 并报 `NOT_IMPLEMENTED`。
- **下一步**：待 A+C 后续长期记忆分支合入后，在新基线上重复运行上述默认 CI 与 `ARIA_W3_CONTINUITY_STRICT=true` 门禁，并通过后再按 [README.md](README.md) 第 5 节做 5 分钟实机抽查。
