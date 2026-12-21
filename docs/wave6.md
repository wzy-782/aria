# Wave 6 — companion art and playable advice

Baseline: `v0.1.0-wave5-pre.1` (`a277aa07`). One active companion, unchanged saves, no new required mods. The prior pre-release is not replaced.

| Goal | Acceptance |
| --- | --- |
| Promote Aria portrait B, rework Ember and Lyra | Keep distinct silhouettes, expressions, movement, accessories, bare nose-free faces, rigged hands and fallback. Compare rendered source and Java output, not just cube counts. |
| Understand intent across turns | Distinguish a request for an actionable objective after discussing plans from actual navigation. Allow semantic escalation, not only keyword matching. Make one useful, verifiable next step visible without accepting a goal or moving the player. |
| Resolve the subject after clarification | Preserve the selected current visible creature and its type through lookups. Re-check visibility and ambiguity. Do not treat an unknown temperament as safe or disclose private name tags. |
| Answer unfamiliar gameplay questions | Separate recipe inputs from actual usage. Consult public installed guide resources and aliases; retrieve external sources where enabled when evidence is missing. Distinguish unqueried, disabled, no match, failure and useful evidence. No free-form model URLs, commands or file access. |
| Stop output format leaks | Reject malformed tool/JSON fragments without executing them. Keep legitimate dialogue, protect movement, and do not expose protocol IDs in ordinary play. |
| Measure helpfulness | Replay the player's Chinese turns plus controls and unfamiliar examples; verify that relevant facts or actionable steps actually reach the response path. Use opt-in local diagnostics with no player data or raw messages. |

## What changed

- After attaching the recent exchange for this player and companion, re-evaluate omitted subjects and ambiguous planning intent. A first-round `plan_next_step` signal can request a proposal using the original player text, not accept a goal, edit the save or order movement. A direction question after a specific destination stays a direction question. A vague reply in an open planning turn is replaced by a visible step from the verified proposal, not just a hidden structured field. With no better lead, an empty verified inventory in the Overworld can prompt a gathering goal; it does not assert that a tree exists nearby or the vanilla recipe works.
- Questions about visible modded objects can use a bounded excerpt from the owning mod before the first provider round. The index reads Chinese/English names, supported public text manuals, and plain public Patchouli entries (including same-pack book metadata). Maximum 2 MiB per mod, 32 MiB total and 8,192 reads per reload. Unsupported markup or uncertain unlock rules are skipped. A mention in a creature article can identify an item. A guide is untrusted, never a current inventory/recipe fact or action authorization.
- Without an excerpt, eligible turns can prefetch an allowed document when the provider is configured, the existing external-documents toggle permits it and at least 7 s remain. This reserves the 6 s retrieval deadline plus 1 s, not a guarantee of provider latency. The request uses a resolved object/mod identifier, not a copy of the chat. Current recipes win. Local documentation, optional network documentation and cloud dialogue are different paths. No global search, no new allowed sites, no per-mod answer table. See [upstream evidence](integrations.md#10-wave-6--installed-reference-material-and-identity-2026-12-21).
- Creature clarification retains a type key in bounded session history. It must still match a unique current observation; this is not an instance tracker. Entity hints include safe type-specific translation keys and taming state when exposed. Unknown disposition is not evidence of safety. Ordinary dialogue prefers a display name over a resolved registry ID. Protocol-only replies cannot request actions or memory writes; with two visible options a broken reply can still ask which one the player meant.
- `-Daria.queryDiagnostics=true` enables the local `aria.query` summary. `planning`, `subject`, `nearby`, `guide`, `external`, `docs`, `rounds`, `malformed` are fixed labels, enums or counts. `guide=true` means a reference was attached to turn context, not that a model used it. `external=found` includes cache hits. `no_match`, `not_requested`, `off`, `blocked`, `budget`, `unavailable` and `failed` are distinct. Never request an API key, raw chat or full log for triage.

## Visual acceptance (offline)

[Trio vs reference](../reports/w5-3d-models/renders/trio_vs_reference.png) · [orthographic lineup](../reports/w5-3d-models/renders/trio_lineup_ortho.png). The first row of the comparison is concept art. All other images are software projections of implemented geometry, not Minecraft screenshots. Aria's mesh matches the approved B study; only fingertip texels and padding changed in its atlas. Ember's copper bob, brow, grin, goggles and workwear were reworked; Lyra's curls, folded brim, eyes and cape were reshaped. Asymmetric idle stances blend out before special poses. The colliders, save format and single-companion controls did not change.

| Editable source | Solid boxes + overlays | Bones | Total triangles | Visible rest quads | Differing pixels, front / rear |
| --- | ---: | ---: | ---: | ---: | ---: |
| [Aria](../reports/w5-3d-models/aria/model/aria_v2.bbmodel) | 360 + 2 | 48 | 4,324 | 2,120 | [24 / 7](../reports/w5-3d-models/aria/renders/aria_java_parity.png) |
| [Ember](../reports/w5-3d-models/ember/model/ember_v2.bbmodel) | 354 + 2 | 46 | 4,252 | 1,994 | [21 / 22](../reports/w5-3d-models/ember/renders/ember_java_parity.png) |
| [Lyra](../reports/w5-3d-models/lyra/model/lyra_v2.bbmodel) | 366 + 2 | 51 | 4,396 | 2,102 | [20 / 16](../reports/w5-3d-models/lyra/renders/lyra_java_parity.png) |

A second build from the generators in an empty output directory, using the project rasterizer, reproduced all 19 full-stage files per character byte for byte (mesh, source, texture, validation report and 15 renders). The 512×512 embedded and packaged atlases use 48×48 faces. Zero overlapping UVs reported; all 48 sampled poses passed the configured collision pairs. This does not exclude clipping between samples. Compare Blockbench source vs `RiggedCompanionModel.renderToBuffer` using `ARIA_DUMP_JAVA_QUADS_DIR` on `RiggedCompanionModelTest`: 380×640, 3× SSAA, 28° / 208° yaw, 8° pitch, rest, gentle smile, same projection and texture, 243,200 pixels per view. Differences count any nonzero RGB channel, not just visible changes. Legacy fallback: `-Daria.client.legacyModels=true`.

## 实机验收（待测）

1. 在独立测试实例里换掉旧版 JAR，先停用试装头像包。用一个新档问“你找我有事？”；她若把方向交给你，就接“我不知道怎么走啊”。检查她有没有给出能立即做的事、为什么做。再问“村庄怎么走？”，不应另立目标。
2. 手持怪鱼寻觅器，问“我手上拿的是什么？”“怎么用？”。看她能否说出具体操作、能观察到的反馈和局限。换一件别的模组物品重复。分别试一次关闭、开启「联网文档」，留意 `guide` 与 `external`；关闭不会禁用已安装的公开图鉴。
3. 附近同时有史莱姆和龙、不锁定目标时，问“这是什么生物？”→“龙”→“它能骑吗？”。移开、遮挡或出现同类后追问，不应把上次的个体状态当成当前事实。主动问“注册 ID 是什么？”时可报 ID。
4. 分别选三人查看近距离对话、2/6/12 格、装备预览、持物、跑跳、读书、坐船、光影和帧率。对照旧版时保持相同位置、视角和画质。三人同框只作美术对照，游戏里仍只有一位同行。

## Integration record — 2026-12-21

Clean archive `3ca0f0a2`, JDK 21.0.13.1, NeoForge 21.1.268. Commands run in `mod/` with opt-ins and provider keys unset except for the strict gate:

- `./gradlew verifyJavaToolchain test build --rerun-tasks --offline --no-build-cache --no-daemon --max-workers=5`: 132 suites, 1,313 tests, 1,310 passed, 3 opt-in skips, 0 failures. Deprecated APIs/build features were reported. The separate scripted replay included 18 tests; these overlap with the suite, not 18 additional unique cases.
- `ARIA_W3_CONTINUITY_STRICT=true ./gradlew test --tests '*W3Continuity*' --offline --no-build-cache --no-daemon`: 36/36 tests, 13 distinct scenarios passed.
- `./gradlew runGameTestServer --offline --no-build-cache --no-daemon` with new test worlds twice: 84/84 each, 22 loaded mods. Checked all 15 fixture hashes against the committed inventory directly. On the first start Minecraft logged missing `server.properties` before creating defaults. Optional mixin targets and the intentional shared-memory error case also log warnings. No live profiles used.
- One model, Java vertex submission only: `aria_v2` 74.11 µs (0 B) · `ember_v2` 44.58 µs (0 B) · `lyra_v2` 47.19 µs (0 B) · `legacy_ember` 11.00 µs (5056 B) · `legacy_slim` 3.85 µs (3384 B). The legacy models are simpler and faster in this CPU test. These are neither an in-world frame time nor FPS. A live graphics client, shader compatibility, provider quality and latency are unmeasured.
- `aria-neoforge-1.21.1-0.1.0.jar`: 684 Java 21 classes and 14 resources. Compared both builds entry by entry. Three embedded Blockbench atlases and meshes match the runtime assets; no fixture mods, test code, guide samples, or account settings packaged. SHA-256 of the archived local build: `f1a01e78a609dcc289649f071c8a6aa0058bacda7e4d2449a4d432b7d1f075b0`.
