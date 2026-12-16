# G-Companion 可复现命令清单（`repro-commands.md`）

- **基线提交**：`30363f3fce92d64a106391eed2f660282293e095`
- **隔离工作目录**：`/home/wangziyi_google_com/G-Companion/scratch/repo`（严禁改写 `/home/wangziyi_google_com/aria`）
- **工具链要求**：JDK `21`（只读引用 `/home/wangziyi_google_com/aria/.tools/jdk-21`），Gradle `8.14.2`（`./gradlew`），Python `3`（仅标准库，用于离线校验矩阵 CSV）
- **零云端与安全前置**：所有测试命令均加 `env -u ARIA_LLM_API_KEY`，不配置云端 Key、不依赖 Python/Node 后台服务、不依赖第三方 Mod JAR。

---

## 1. 准备干净的隔离仓库副本（仅需首次执行）

```bash
mkdir -p /home/wangziyi_google_com/G-Companion/scratch
git clone --no-hardlinks /home/wangziyi_google_com/aria /home/wangziyi_google_com/G-Companion/scratch/repo
git -C /home/wangziyi_google_com/G-Companion/scratch/repo checkout --detach 30363f3fce92d64a106391eed2f660282293e095
git -C /home/wangziyi_google_com/G-Companion/scratch/repo rev-parse HEAD
```

预期输出：`30363f3fce92d64a106391eed2f660282293e095`。

---

## 2. 校验补丁完整性与干净基线可应用性（不修改仓库）

```bash
# 在独立临时副本检查补丁能否无冲突应用到干净 30363f3 基线
TMP_CHECK="/home/wangziyi_google_com/G-Companion/scratch/tmp-patch-check"
rm -rf "$TMP_CHECK"
git clone --no-hardlinks /home/wangziyi_google_com/aria "$TMP_CHECK"
git -C "$TMP_CHECK" checkout --detach 30363f3fce92d64a106391eed2f660282293e095
git -C "$TMP_CHECK" apply --check --verbose \
  /home/wangziyi_google_com/G-Companion/output/patches/0001-companion-safe-landing-and-gametests.patch
rm -rf "$TMP_CHECK"
```

预期结果：命令退出码 `0`，4 个目标文件全部 `cleanly` 通过校验。

---

## 3. 复现阶段 1：未修改基线 `30363f3` 实测失败（4 失败 / 1 通过）

若要在干净 `30363f3` 上独立复现“生产代码零改动时的基线失败”，仅提取补丁中的 `AriaCompanionBehaviorGameTests.java` 而不应用生产代码修改：

```bash
export JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21
export ARIA_JDK21_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21
export PATH="$JAVA_HOME/bin:$PATH"

# 1) 在干净 30363f3 副本中仅应用 GameTest 文件（用 reset --hard 清理含 git add -N 的索引态）
git -C /home/wangziyi_google_com/G-Companion/scratch/repo reset --hard 30363f3fce92d64a106391eed2f660282293e095
git -C /home/wangziyi_google_com/G-Companion/scratch/repo clean -fd
git -C /home/wangziyi_google_com/G-Companion/scratch/repo apply \
  --include='mod/src/gametest/java/com/aria/companion/gametest/AriaCompanionBehaviorGameTests.java' \
  /home/wangziyi_google_com/G-Companion/output/patches/0001-companion-safe-landing-and-gametests.patch

# 2) 运行纯 Vanilla + Aria 无头 GameTestServer（无第三方 Mod，无 API Key）
cd /home/wangziyi_google_com/G-Companion/scratch/repo/mod
env -u ARIA_LLM_API_KEY ./gradlew --no-daemon \
  --init-script /home/wangziyi_google_com/G-Companion/output/patches/companion-gametest.init.gradle \
  runGameTestServer
```

预期结果（与 `/home/wangziyi_google_com/G-Companion/scratch/evidence/baseline_gametest_fail.log` 一致）：
- 退出码非 `0`（`4 required tests failed :(`）：
  - `s1HazardBlocksRejectedAndRecallLandsOnOnlySafeRearFlankNoDamage` **FAIL**（岩浆块/火/灵魂火/凋零玫瑰/细雪均误判安全，召回落至岩浆块+火）
  - `s2NoSafeLandingRefusesFallbackToUnsafePlayerPosition` **FAIL**（1×1 下半砖+熔岩强生新旅伴，并将现有旅伴传至玩家危险坐标）
  - `s3OpenFlatGroundAvoidsCrosshairCenterWhenFacingEast` **FAIL**（开阔平地朝东落入正前方 `{2,0}`）
  - `s4UnloadedChunkProbeReturnsFalseWithoutForceLoading` **FAIL**（`safe=true, loadedAfter=true` 触发区块强加载）
  - `s5LocalControlAndNoKeyJavaLiveMakeZeroCloudRequests` **PASS**（0 出站 HTTP 请求）

---

## 4. 复现阶段 2：应用最小修复补丁后复测全通（GameTest 5/5 + JUnit 200/200）

```bash
export JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21
export ARIA_JDK21_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21
export PATH="$JAVA_HOME/bin:$PATH"

# 1) 还原干净 30363f3（清理含 git add -N 的索引态）并完整应用补丁
git -C /home/wangziyi_google_com/G-Companion/scratch/repo reset --hard 30363f3fce92d64a106391eed2f660282293e095
git -C /home/wangziyi_google_com/G-Companion/scratch/repo clean -fd
git -C /home/wangziyi_google_com/G-Companion/scratch/repo apply \
  /home/wangziyi_google_com/G-Companion/output/patches/0001-companion-safe-landing-and-gametests.patch

# 2) 运行 5 组独立无头 NeoForge 1.21.1 GameTest（纯 Vanilla + Aria，0 第三方 Mod）
cd /home/wangziyi_google_com/G-Companion/scratch/repo/mod
env -u ARIA_LLM_API_KEY ./gradlew --no-daemon \
  --init-script /home/wangziyi_google_com/G-Companion/output/patches/companion-gametest.init.gradle \
  runGameTestServer

# 3) 运行 JDK 21 工具链核验 + 全量 JUnit 单元测试（25 套件 / 200 用例）
env -u ARIA_LLM_API_KEY ./gradlew --no-daemon verifyJavaToolchain test --rerun-tasks
```

预期结果：
- `runGameTestServer`：`All 5 required tests passed :)`，`BUILD SUCCESSFUL`（无任何云端请求）
- `verifyJavaToolchain test`：`25 suites / 200 tests` 全通（原 195 + 新增 `AriaCompanionSafeLandingUnitTest` 5 个），`BUILD SUCCESSFUL`

---

## 5. 离线校验行为矩阵 CSV（无需 Minecraft 或网络）

```bash
# 校验汇总矩阵（67 条）与各分域矩阵
python3 /home/wangziyi_google_com/G-Companion/output/qa/check_matrix.py \
  --repo-root /home/wangziyi_google_com/G-Companion/scratch/repo \
  --fail-on-warnings \
  /home/wangziyi_google_com/G-Companion/output/behavior-matrix.csv

python3 /home/wangziyi_google_com/G-Companion/output/qa/check_matrix.py \
  --repo-root /home/wangziyi_google_com/G-Companion/scratch/repo \
  --no-observed --fail-on-warnings \
  /home/wangziyi_google_com/G-Companion/output/move/move_matrix.csv \
  /home/wangziyi_google_com/G-Companion/output/combat/combat_matrix.csv \
  /home/wangziyi_google_com/G-Companion/output/qa/qa_matrix.csv
```

预期结果：所有文件 `0 errors, 0 warnings`，退出码 `0`。

---

## 6. 核对 Session A 工作树零污染 & 交付目录纯净检查

```bash
# 确认 Session A 仓库未被切换或污染（仅只读观察）
git -C /home/wangziyi_google_com/aria rev-parse --abbrev-ref HEAD

# 确认 output/ 不含密钥、JAR、世界存档、缓存或私有仓库副本
find /home/wangziyi_google_com/G-Companion/output -type f \
  \( -name '*.jar' -o -name '*.nbt' -o -name '*.dat' -o -name '.env*' -o -name '*.key' -o -name '*.log' \)
```

预期结果：第二条命令输出为空（0 个违禁文件）。

---

## 7. 无 GUI 环境下的实机手工核查步骤索引

由于当前执行容器无图形桌面，所有 `verification_layer = manual_observation` 条目均诚实保持 `manual_unverified`，切勿把上述 JUnit / 无头 GameTest 成功当作实机客户端通过。在具备 NeoForge `1.21.1` 桌面客户端的环境，请按以下文档逐项手工核查：
- 单人 `ESC` 暂停 30s、对话界面非暂停、`J` 呼唤准星避让、保存退档重进、低模拟距离自然区块卸载、断网中文 IME 与气泡渲染：详见 `output/qa/qa_acceptance_plan.md` §5.2
- 施工转身避让与鞘翅/乘船高速移动实机观感：详见 `output/move/movement_scenarios.md`（`MOVE-FLW-02`、`MOVE-SPEED-03`、`MOVE-RELOAD-02`、`MOVE-UNLOAD-03`）
- 隐藏盔甲外观、手持物与受击红闪/气泡实机核查：详见 `output/combat/combat_scenarios.md`（`CMB-MO-01`）
