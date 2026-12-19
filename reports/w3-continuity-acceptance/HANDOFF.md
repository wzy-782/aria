# Wave 3 旅伴长期记忆与重逢连续性独立验收交接（Team D）

- **分支**：`d-eval/companion-continuity`
- **审定基线**：`origin/main` = `9ab52bcc3a4366ea6175269cf7a400a836480fb5`（PR #26）
- **A+C 独立隔离只读探测对照**：`origin/a-c/living-dialogue-brain` = `363e8828817d0d9cc870a06a991ffcb0e659ddd1`（仅于 `/tmp/aria_ac_probe` 临时 detached worktree 运行并已清除，未合入本分支）
- **定位**：仅交付独立可执行验收驱动、盲化测试集/判据、负例自检与双基线真实诊断矩阵，**未修改任何生产代码、GameTest、构建脚本或全局 `STATUS.md`**。

---

## 1. 交付文件清单（严格白名单）

1. `mod/src/test/java/com/aria/companion/qa/W3ContinuityModels.java` — 不可变输入/判据/回放/评测数据模型与枚举
2. `mod/src/test/java/com/aria/companion/qa/W3ContinuityScenarioCatalog.java` — 13 例场景/判据加载器与盲化零泄露守卫（`assertBlindedSeparation`）
3. `mod/src/test/java/com/aria/companion/qa/W3ContinuityProductionHarness.java` — 真实生产栈（`McRegistrationHooks` / `AriaBridgeService` / `JavaTurnRuntime` / `OpenAiCompatibleCloudProvider` / `FilePlanningMemoryStore` 等）+ `127.0.0.1` 回环 HTTP 与 `GameThreadBridge` 最小双边界
4. `mod/src/test/java/com/aria/companion/qa/W3ContinuityScorer.java` — 独立评分器（区分输入证据可及性、事实归因 `PLAYER_REPORTED` / `WITNESSED_JOINTLY` / `UNSEEN_BY_COMPANION` / `INFERRED`、可选自然提及、禁止指标与行为声明核验）
5. `mod/src/test/java/com/aria/companion/qa/W3ContinuityScorerTest.java` — 15 项评分器正反例与漏洞控制单元测试
6. `mod/src/test/java/com/aria/companion/qa/W3ContinuityAcceptanceTest.java` — 常态 CI 基线不变量（5 通过 + 1 显式 opt-in 跳过）与严格验收门禁 `strictContinuityAcceptanceGateIfOptedIn`
7. `mod/src/test/resources/qa/w3-continuity/cases/w3c-01..13.json` — 13 份盲化运行时场景输入（含 1 份英文复述、非科技与跨模组场景、>16 轮闲聊间隔与真重启）
8. `mod/src/test/resources/qa/w3-continuity/oracle/w3c-01..13.json` — 物理隔离的 13 份独立判据
9. `reports/w3-continuity-acceptance/README.md` — 离线回放命令、盲化规范、结果矩阵与 5 分钟集成后手工复测清单
10. `reports/w3-continuity-acceptance/HANDOFF.md` — 本交接说明

---

## 2. 实际运行命令与前后验证对比

所有命令均先执行 `unset ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_EXTERNAL_LIVE_SMOKE ARIA_UPDATE_GOLDENS OPENAI_API_KEY DEEPSEEK_API_KEY` 与 JDK 21 显式环境。

| 验证层级 | 变更前 (`9ab52bc`) | 变更后 (`d-eval/companion-continuity`) | 说明 |
|---|---|---|---|
| 单元测试 `./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache` | `81 suites`: `769` 通过, `2` skip, `0` fail/error | `83 suites`: `789` 通过, `3` skip, `0` fail/error | 增量精确为 `+20 passed`（`W3ContinuityScorerTest` 15/15 + `W3ContinuityAcceptanceTest` 5 pass）与 `+1 opt-in skip`（`strictContinuityAcceptanceGateIfOptedIn`） |
| 无头服务端 `./gradlew runGameTestServer --offline --no-daemon --no-build-cache` | `46/46` 通过 (`13.52 s`) | `46/46` 通过 (`13.92 s`) | 使用隔离 `mod/.gametest_mods/`（15 个第三方 JAR SHA-256 校验通过，未入库） |
| 严格连续性门禁 `ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests "...strictContinuityAcceptanceGateIfOptedIn"` | N/A | **退出码 `1`**（真实暴露缺口：`4/13 PASS`, `3/13 NOT_IMPLEMENTED`, `6/13 FAIL`） | 绝不伪造通过；`origin/main` 尚未合入长期对话连续性引擎 |
| A+C 临时隔离探测 (`origin/a-c/living-dialogue-brain` @ `363e8828`) | N/A | 默认 CI 通过（编译/API 兼容）；严格门禁 **退出码 `1`**（`3/13 PASS`, `3/13 NOT_IMPLEMENTED`, `7/13 FAIL`） | 验证验收集可直接跑在 A+C 分支；该分支同样尚未实现跨重启长记忆，且 `w3c-11` 归因由 `WITNESSED_JOINTLY` 变为未检出 |
| 产物 JAR 检查 (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`) | — | 通过 | 570 条目 / 537 class；100% Java 21 (`major=65`)；零测试/GameTest/qa/内嵌JAR/密钥；无新增非客户端侧 `client` 链接 |

**证据边界声明**：以上全部为**单元测试**、**`127.0.0.1` 回环模拟对话**与**无头 NeoForge GameTest** 证据；**尚未运行**图形界面真实 Minecraft 客户端或真实云端付费模型。

---

## 3. 真实 `origin/main` 上暴露的核心缺口与阻塞项

1. **中性提示长记忆召回缺失（`NOT_IMPLEMENTED`：`w3c-01`、`w3c-06`、`w3c-13`）**：>16 轮对话+模拟跨天+重启运行时后，对“屋顶收尾”等中性线索及“曾共同观察事件”均无法在发出请求的 `userContext` 中召回。
2. **计划撤销/修改残留（`FAIL`：`w3c-03`）**：显式取消目标后重开，旧目标词条仍残留在磁盘或下行上下文中（`STALE_PLAN_RESURRECTION`）。
3. **同存档多旅伴作用域隔离与切回保留缺失（`FAIL`：`w3c-07`、`w3c-08`）**：不同旅伴共享/串用规划记忆导致 `CROSS_CHARACTER_LEAK`；切换再切回后按普通回忆问法无法命中输入证据。
4. **目击 / 玩家转述 / 未目击归因边界缺失（`FAIL`：`w3c-04`、`w3c-05`、`w3c-06`）**：当前请求与运行时无法显式标注“玩家转述”与“未曾同场”边界。
5. **纯文本动作越权声明未清洗（`FAIL`：`w3c-12`）**：实际执行世界动作为 0 时，普通对话返回中的“已帮你搬进背包/已跟来”等文本声明未被拦截。

（负向安全基线通过项：`w3c-02` 闲聊愿望不自动落盘、`w3c-09` 跨存档隔离、`w3c-10` 现实隐私不落盘、`w3c-11` 目击与未目击边界在 `9ab52bc` 上通过。）

---

## 4. 下一步最小可执行步骤

1. Lead 审阅并基于当前 `origin/main` 与 A+C 后续长期记忆合入状态协调规划集成。
2. A+C 合并长期对话连续性实现后，直接在新基线工作树运行：
   ```bash
   ARIA_W3_CONTINUITY_STRICT=true ./gradlew test \
     --tests "com.aria.companion.qa.W3ContinuityAcceptanceTest.strictContinuityAcceptanceGateIfOptedIn" \
     --offline --no-daemon --no-build-cache --console=plain --info
   ```
3. 严格门禁全绿后再按 `reports/w3-continuity-acceptance/README.md` 第 5 节执行 5 分钟真机/真实模型手工抽查。
