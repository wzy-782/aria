# Aria 创作设定

玩家装进一个陌生整合包，捡到一件没见过的东西，想问身边的人有什么用。她能查清这个包里的做法，也记得两人为什么出门。至于明天去地牢、盖屋子还是改做别的，由玩家决定。

这里是写作和人物设计的现行入口。先读[决定与留白](decisions.md)，再查有关人物和事件。**已定**约束后续创作；**候选**可以试写；**留白**不设标准答案。样稿里的事件没有在玩家的存档里发生过。与旧简报、过往评审或样稿标注冲突时，以现行决定为准。

## 从哪里读

| 问题 | 资料 |
|---|---|
| 她们从哪里来，为什么愿意去远方？ | [故乡](world/homeworld.md) · [测绘局](world/bureau.md) · [门与外派](world/expeditions.md) |
| 局里为什么会用一件自己造不出来的东西？ | [手册与藏品](world/artifacts.md) · [三件物品的档案摘录](documents/independent_curios.md) |
| 三人分别在意什么？ | [Aria · 艾莉娅](characters/aria/README.md) · [Ember · 艾姆柏](characters/ember/README.md) · [Lyra · 莉拉](characters/lyra/README.md) |
| 不看署名，能听出是谁吗？ | [先盲读](dialogue/blind_samples.md) · [对照场景](dialogue/situations.md) · [核对答案](dialogue/blind_key.md) |
| 想先读一个完整故事？ | [第三仓库，奥斯卡退休的五份文书](correspondence/oscar_retirement.md) |
| 她离家后，那边的生活怎样了？ | [面包房给 Aria 的信](correspondence/aria_letters.md) · [Ember 的家书](correspondence/ember_letters.md) · [借书房给 Lyra 的信](correspondence/lyra_letters.md) |
| 人物的外形参考是什么？ | [三人概念图](art/Aria-Trio.png) · [美术组对照说明](../reports/e-art/art/art_direction.md)。概念图只作造型参考，图案不能用来推断组织、身世或装备能力。 |

## 写给谁看

人物卡把初见印象、可谈的履历、当前存档所知和作者私稿分开。写作时可以读全卡；给玩家的答复只能用当前角色有理由知道、也适合在此时说的那部分。玩家问一道配方时，无需先听她的履历。

信件和档案保留完整正文、写作注释与阅读顺序。看一篇时，先找出写信的人眼下要办的事。写续篇时，想想上一封信发出以后，谁的日子真的变了。不要为了让人读信，把正常游戏功能锁在信件后面。

## 和游戏的关系

这些文件是创作源稿，**不会被游戏自动读取**。[Java 人格提示词](../mod/src/main/java/com/aria/companion/providers/CompanionPersonaPrompt.java)由[请求组装器](../mod/src/main/java/com/aria/companion/providers/CloudPromptAssembler.java)使用。修改卡片或新增信件不等于游戏已能引用、投递或记住它们。不要把整份作者资料传给模型。

[v2 基础索引](v2-index.json)含 11 篇，[增补索引](v2-index.additions.json)含 6 篇。每个角色有 8 篇共有材料和 3 封对应私信。索引中的 `single_companion_per_save` 是旧样稿按单一角色检查投递隔离的口径，不规定存档能否换人。`source_sections` 和文中的模块编号是最初审稿时的出处，不是需要随游戏安装的文件。

从仓库根目录运行 `python3 reports/c-letters/validate_letters.py` 校验索引、锚点、顺序和受众。有原始模块资料的编辑可以另加 `--input-dir <目录> --strict-inputs` 核对章节。校验通过不代表游戏已实现通信系统。
