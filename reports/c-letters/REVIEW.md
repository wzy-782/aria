# Aria C · Aria 与 Lyra 私人通信第二批（`C-Letters`）审查与验收总结（`REVIEW.md`）

> 历史评审记录。文中的分工、旧路径和行号指当时的版本，不是现行写作要求。请以[现行设定](../../narrative/README.md)为准。

- **审查批次**：`Aria C · Aria 与 Lyra 私人通信第二批`（`c-narrative/private-letters`）
- **仓库基线**：`wzy-782/aria` commit `23b7233785b08634a4c9d08700b73827f14efa40`（独立副本 `/home/wangziyi_google_com/C-Narrative/repo`，已验证 `reports/c-narrative/` 与主工作区 `/home/wangziyi_google_com/aria` 零改动、零推进至远端）
- **参与角色**：`coordinator`（主编协调与集成校验）、`aria`（Aria 私人来信作者，独占 [`aria/aria_letters.md`](../../narrative/correspondence/aria_letters.md)）、`lyra`（Lyra 私人来信作者，独占 [`lyra/lyra_letters.md`](../../narrative/correspondence/lyra_letters.md)）、`editor`（独立只读审稿与盲读，独占 [`checks/`](checks/wave2_editor_review.md)）
- **关键边界声明**：
  1. 本批所有人工/AI 审稿、匿名短评盲读与离线脚本校验，**不替代真人玩家体验或用户研究，亦不证明 Minecraft 1.21.1 NeoForge 游戏内收发器、文书柜 UI 或存档投递系统已实现**。
  2. 原批 [`v2-index.json`](../../narrative/v2-index.json) 保持零改动；所有新增 6 条仅收于 [`v2-index.additions.json`](../../narrative/v2-index.additions.json)，由可复跑双根校验脚本 [`validate_letters.py`](validate_letters.py) 合并检查。

---

## 一、两阶段审稿历程与缺陷闭环汇总

### Wave 1（第 1 封样稿交叉互审与修订闭环）
详见 [`checks/wave1_peer_review.md`](checks/wave1_peer_review.md)：
- **`aria` 与 `lyra` 先分别交付 `v2.aria.01` 与 `v2.lyra.01` 并交叉互审**，随后 `@editor` 初审给出 `0` 个 P0、`2` 个 P1、`1` 个 P2：
  - `CL-W1-ARIA-01`（P1）：`v2.aria.01` 追问答复中的「跨门这趟」在跳过共有机关公文时突兀；正文 L36 向熟人解释「驿递…测绘局转递处…收信条子」易歧义且偏说明书口吻。已修订为口语「出这趟远差连人都没准头」与无歧义「昨儿刚拿到你留在测绘局转递处的寄信条子」→ **`CLOSED`**。
  - `CL-W1-ARIA-02`（P2）：微收 `v2.aria.01` 报数感与「门闩/铁闩」重复，并精简「旧街草图」复述感 → **`CLOSED`**。
  - `CL-W1-LYRA-01`（P1）：`v2.lyra.01` L35 删去借书房熟客单里面向玩家的体裁标签词「那两本通俗小说，」，L37 删去重复「记」字 → **`CLOSED`**。

### Wave 2（盲读、六封全量复核与可删解释精简闭环）
详见 [`checks/wave2_editor_review.md`](checks/wave2_editor_review.md)：
- **匿名短评盲读（先落盘后开盲）**：
  - `@editor` 在打开 `voice/aria_card.md`、`voice/lyra_card.md` 与 Wave 2 扩写正文前，先仅依据 [`blind_comments_sheet.md`](blind_comments_sheet.md) 将 `#C01`–`#C06` 判读写入 `checks/wave2_editor_review.md` 第一节（且如实披露 Wave 1 已知及看板 `#44`–`#46` 的前置文本暴露），随后开卡复核对照答案 **6/6** 命中：
    - **Aria（3/3 命中）**：`#C04`（`v2.aria.01`：「叫她拆吧，给狗钉窝比留钱备用强。」）、`#C06`（`v2.aria.02`：「明着给哪肯收，当时也只好绕个弯。」）、`#C02`（`v2.aria.03`：「账平了就好，店招牌早晚都要换的。」）。
    - **Lyra（3/3 命中）**：`#C03`（`v2.lyra.01`：「我就记得那回的糖渍李子挺甜的。」）、`#C01`（`v2.lyra.02`：「旧铜片怎么还带柠檬糖味，怪有趣的。」）、`#C05`（`v2.lyra.03`：「这下不用寄了，正好留着下雨天翻翻。」）。
- **每条线可删减解释修订（Wave 2 四项 P2 精简采纳闭环）**：
  - `CL-W2-ARIA-01`（P2）：`v2.aria.02` L103 删去向熟人交代资金过手路径（「以『预付冬柴押金』的名义，经他手在街角柴行账上」→「偷偷用『预付冬柴押金』在房东账上替铺子压了一笔钱」），L105 删去性格自我注脚「我做买卖向来一码归一码，」→ **`CLOSED`**。
  - `CL-W2-ARIA-02`（P2）：`v2.aria.03` L168 删去感叹尾句「，往后再回来怕要认岔」，L185 追问答复去掉小结尾巴「钱就算花在实处」→ **`CLOSED`**。
  - `CL-W2-LYRA-01`（P2）：`v2.lyra.02` L99 经办书记员改猜「多半是哪家点心铺的号牌」（避免提前泄露 L101 凯斯特太太洗衣牌乌龙的喜剧包袱），L118 追问答复删去「我也说不准」后强圆场的糖水书签猜测 → **`CLOSED`**。
  - `CL-W2-LYRA-02`（P2）：`v2.lyra.03` L159 删去与后文重复的「不折腾寄回了」，L161 删去向玩家解释用途的「留作往后借书底钱」改为「余下十四枚仍挂在你名下，那两册原书就归你留着吧。」→ **`CLOSED`**。
- **终审关闭结果**：Wave 1 与 Wave 2 累计全部缺陷已**全数关闭（`P0 = 0`、`P1 = 0`、`P2 = 0` 未闭环）**。

---

## 二、6 封新增私人来信实测指标与独立性检查

以下字数与状态均于所有修订完稿后通过 [`validate_letters.py`](validate_letters.py) 与 `@editor` 终审实测得出：

| 条目 ID | 所属文件与锚点 | 受众 | `### 可直读正文` 汉字数（非空白） | 可选短评字数（去引号，5–20 档） | `requires_received` | 核心检查结论 |
|---|---|---|---|---|---|---|
| `v2.aria.01` | [`v2-aria-01`](../../narrative/correspondence/aria_letters.md#v2-aria-01) | `aria` | **258**（283） | **16** | `[]` | 市井柴粉账与棕耳老狗；舍留钱修窝 |
| `v2.aria.02` | [`v2-aria-02`](../../narrative/correspondence/aria_letters.md#v2-aria-02) | `aria` | **261**（290） | **16** | `["v2.aria.01"]` | 88 铜子工料明细与冬柴押金；绕弯照顾人情 |
| `v2.aria.03` | [`v2-aria-03`](../../narrative/correspondence/aria_letters.md#v2-aria-03) | `aria` | **253**（276） | **16** | `["v2.aria.02"]` | 封河对半抵账与改换店招；诚实未知能否回街 |
| `v2.lyra.01` | [`v2-lyra-01`](../../narrative/correspondence/lyra_letters.md#v2-lyra-01) | `lyra` | **267**（294） | **15** | `[]` | 逾期两本孤本小说、14 枚记账与第 47 页李子皮 |
| `v2.lyra.02` | [`v2-lyra-02`](../../narrative/correspondence/lyra_letters.md#v2-lyra-02) | `lyra` | **301**（329） | **17** | `["v2.lyra.01"]` | 柠檬糖水味黄铜圆片送错局与两副老花镜乌龙 |
| `v2.lyra.03` | [`v2-lyra-03`](../../narrative/correspondence/lyra_letters.md#v2-lyra-03) | `lyra` | **296**（325） | **17** | `["v2.lyra.02"]` | 问明运费改 80 押金扣 66 余 14，铜片垫瘸腿木架 |

### 专项边界与跨情境复核结论
1. **隔封声线辨识度**：
   - 寄件人 `贝特·兰德` 聚焦面粉、松柴、铜子账、老狗与封炉/揉面，与管账严谨带冷幽默的图书馆员 `奥蕾莉亚·霍恩` 截然分离；`Aria` 与 `Lyra` 的短评及追问答复分别呈现「务实算账、体贴留台阶」与「嗜甜记趣、松弛留白」差异。
2. **跳过中间信、逆序阅读、漏看短评与未读信问答**：
   - `02` 与 `03` 均在首段自然补全人物与旧物背景，跳过第 `02` 封或逆序先读 `03` 后补读 `01`/`02` 均无逻辑断层且不剧透前封幽默细节；`v2.lyra.03` 刻意不透露 `v2.lyra.02` 的柠檬糖与老花镜错认梗。
   - 玩家完全不读信、漏看全部短评/追问或拆除搬迁接收器，均不阻断物品识别、整合包配方核对、动态冒险规划，亦不触发任何云端调用或惩罚机制。
3. **红线与禁忌隔离**：
   - 未扩写主线任务；Aria 线未泄露托马斯、返程名额、六年通函、埃德温证词冲突、银印、第四座城、妹妹候选或旧恋人；Lyra 线未关联第 `417` 号异常档案、年龄或检疫争议与恐怖诅咒；未出现跨旅伴串场、NPC 代工生产承诺、v1 禁词或舞台动作斜体 `*...*`。

---

## 三、17 条合并索引校验与分存档可见矩阵

`validate_letters.py --strict-inputs` 在不修改 [`v2-index.json`](../../narrative/v2-index.json) 及既有相对路径的前提下，分别从 `reports/c-narrative/` 与 `reports/c-letters/` 双根目录解析 11 + 6 = **17** 条材料并校验通过（67 条次 `source_sections` 引用与 `input/Aria-Module-00..06.md` 标题 100% 匹配，且 当时的外部测试脚本 `test_validate_letters.py` 7 项正反测试全部通过）：

| 单旅伴存档 | 可见公共条目（8 条） | 可见私人条目（3 条） | 总计（11 条） | 隔离确认 |
|---|---|---|---|---|
| **Aria 存档** | `v2.oscar.01..05` + `v2.curio.01..03` | `v2.aria.01`、`v2.aria.02`、`v2.aria.03` | **11** | 不含 `v2.ember.*` 与 `v2.lyra.*` |
| **Ember 存档** | `v2.oscar.01..05` + `v2.curio.01..03` | `v2.ember.01`、`v2.ember.02`、`v2.ember.03` | **11** | 不含 `v2.aria.*` 与 `v2.lyra.*` |
| **Lyra 存档** | `v2.oscar.01..05` + `v2.curio.01..03` | `v2.lyra.01`、`v2.lyra.02`、`v2.lyra.03` | **11** | 不含 `v2.aria.*` 与 `v2.ember.*` |

---

## 四、已验证与未验证分层清单及创作者待决说明

| 验证维度 | 状态 | 依据与局限说明 |
|---|---|---|
| **文档与人工/AI 静态审校** | **已通过** | `wave1_peer_review.md` 与 `wave2_editor_review.md` 全量实读、`6/6` 短评盲读与 P0/P1/P2 清零（**不计作真人用户研究**） |
| **自动化索引与内容脚本校验** | **已通过** | `validate_letters.py --strict-inputs`（Exit 0，17 条合并无环、汉字/短评字数与禁词合标）+ 7 项离线对抗单测（`OK`） |
| **模拟 / Mock 投递演练** | **未执行** | 本轮未模拟多日事件窗推进、存档序列化或界面分页截断 |
| **真实游戏实机（MC 1.21.1 NeoForge）** | **未验证** | 尚未接入游戏内文书柜阅读 UI、远地通信接收器投递触发及原版界面分页渲染 |
| **云端模型实测** | **未调用** | 本批次纯离线叙事样稿与校验，严格零云端 API 调用、零真实 Key 使用 |

- **创作者裁决事项**：**无阻断性争议，可直接收尾。** 所有新引入配角与日常细目（`贝特·兰德`、`奥蕾莉亚·霍恩`、`凯斯特太太`、孤本小说与实用手册书名、`压扁的黄铜刻齿圆片`、88/80 铜子物价例示与相对历日）均已在文首及元数据显式标注为**作者设定候选**；后续若进入正式入戏资源化阶段，创作者仅需按需保留或微调这些候选名词，未涉及任何替玩家做出的不可逆决定或正史冲突。
