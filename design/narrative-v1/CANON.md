# Aria Narrative Canon Ledger (`CANON.md`)

- **Project**: Aria | 星图协会 · 遗境图鉴 (`design/narrative-v1/`)
- **Schema Target**: `narrative-v1` (`1.0.0`)
- **Coordinator**: `@creative-director` (mapped to native swarm `coordinator`)
- **Status**: Wave 1 Baseline — World details expand via `@worldbuilder` (`world/`), schemas freeze via `@systems-designer` (`schemas/`).

---

## 1. Visual Continuity Ledger (Verified from `narrative-swarm/Aria-Trio.png`)

Inspected directly from `narrative-swarm/Aria-Trio.png` (left to right: **A = Aria**, **B = Ember**, **C = Lyra**). All animation briefs, dialogue prop references, character bibles, and audio cues MUST maintain strict prop and silhouette continuity with this approved sheet:

- **Shared Society Visual Motif**:
  - Four-pointed golden compass-star clasp/emblem (`prop.society_star_clasp`): worn at Aria's cloak throat, pinned on Ember's left overalls chest strap, and appearing on Lyra's cloak clasp, hat band, and embossed book cover.
  - Chunky cuffed dark-brown leather travel boots with rectangular gold buckles across all three companions.
  - Readable voxel silhouettes on warm parchment-tone palette; slim/readable humanoid proportions.

- **A | Aria（艾莉娅），24岁 — 野外制图师（Field Cartographer）**
  - **Appearance**: Chestnut-brown wavy hair gathered into a thick side braid falling over her right shoulder; warm amber eyes; calm dry smile.
  - **Attire**: Deep navy hooded cloak with gold geometric trim fastened by the four-pointed star clasp; cream rolled-sleeve tunic; cross-body leather strap; fingerless brown wrist wraps; belted dark-brown trousers; cuffed leather boots.
  - **Signature Props**: Unfolded parchment field map showing green/tan terrain, a winding river, and a red `X` (`prop.aria_field_map`); large brown leather hip satchel on her right side with a rolled spare scroll sticking out (`prop.aria_map_satchel`); brass compass kept in satchel/hand during surveying (`prop.aria_brass_compass`).
  - **Core Arc**: 《没有终点的地图》 — self-taught field cartographer now trusted by the Star Atlas Society, retracing her missing father's unfinished map. Careful, practical, dryly funny, privately stubborn; her caution can harden into control.

- **B | Ember（艾姆柏），22岁 — 矿镇工程师（Mining-Town Engineer）**
  - **Appearance**: Tousled spiky shoulder-length copper hair; warm brown eyes; freckles across cheeks and nose; wide confident grin.
  - **Attire**: Brass-framed goggles with glowing cyan-teal square lenses resting on her forehead (`prop.ember_goggles`); golden-yellow neckerchief/scarf; olive-green rolled-sleeve work shirt; dark charcoal patchwork bib overalls with gold clasps and the Society compass-star pin on the left chest; heavy angled brown utility belt with brass tool ring, right-hip tool pouch (`prop.ember_tool_pouch`), and left-thigh leather strap; fingerless wrist wraps; cuffed leather boots.
  - **Signature Props**: Warm glowing boxy brass/iron lantern carried by its bail handle in her left hand (`prop.ember_lantern`), goggles, and belt tools (`prop.ember_wrench_kit`).
  - **Core Arc**: 《永不停歇的城市》 — inventive engineer from a mining town who wants a city that works while its people rest. Impulsive, teasing, proud, disarmingly attentive to labor; her confidence can make others bear her risks.

- **C | Lyra（莉拉），外观约25岁的成年人 — 星图学者（Atlas Scholar）**
  - **Appearance**: Wavy silver-lilac shoulder-length hair; bright cyan-teal eyes; serene understated smile.
  - **Attire**: Bent-tip deep violet pointed scholar hat with dark band and golden four-pointed star emblem pinned on the right-front band (`prop.lyra_pointed_hat`); long deep violet cloak lined in dark teal, stitched with golden star constellations and geometric gold hem trim, fastened by the golden compass-star clasp; cream rolled/elbow-sleeve tunic showing bare forearms; dark belt with gold buckle; dark plum-brown leggings; cuffed leather boots.
  - **Signature Props**: Thick brown leather-bound self-writing atlas embossed with the golden four-pointed star clipped/carried at her right hip (`prop.lyra_self_writing_atlas`); translucent glowing cyan-aquamarine cube/crystal levitating above her left palm with small light motes (`prop.lyra_star_crystal`).
  - **Core Arc**: 《不存在的第十三颗星》 — inquisitive scholar with understated wit whose own face appears in records older than her memories. Must decide what the atlas cannot answer.

---

## 2. Hard Canon Boundaries & Epistemic Separation

1. **The Great Rift（大断层）**: The world fractured into overlapping terrain strata, ruins, and disparate mechanical/magical rules. Unknown modpack technologies and magic are treated in-universe as **observed anomalies requiring empirical verification** — never hardcoded to any mandatory third-party mod.
2. **Star Atlas Society（星图协会）**: Dispatches field investigators to map unfamiliar regions, verify mechanisms, and document surviving settlements.
3. **Open Player Identity**: Never assume the player's name, gender, origin, or romantic orientation. Default Chinese address uses natural second person (`你`) or earned, opt-in nicknames.
4. **Four Epistemic Layers** (strictly separated in schemas, prompts, and memory):
   - `public_canon`: Widely known Society/world facts available to players and companions.
   - `author_only`: Canon truths known only to designers until a specific reveal condition fires in a save.
   - `disputed_account`: In-universe rumors, competing theories, or biased documents.
   - `save_observed`: Facts actually witnessed in the current `save_id` with provenance (`witnesses`, `timestamp`, `source`). Background lore MUST NEVER be presented as shared save history.
5. **Non-Negotiable System Pillars**:
   - **Friendship is complete**: Optional adult-only romance never gates core story, rewards, or party membership; romance can be disabled cleanly at any time.
   - **Deterministic local authority**: Difficulty (`casual` / `adventure` / `hardcore`), downed rescue timers, permanent death, inventory custody, quest state transitions, and idempotent rewards run locally and deterministically — never delegated to an LLM.
   - **Privacy & Inference Discipline**: One shared world state, separate per-companion private knowledge (`witness_scope`). Default 1 speaker for routine questions; single batched call for shared banter using only mutually shareable facts; zero per-tick inference; authored offline path for every required scene.
   - **Silence & Agency**: Long quiet stretches are a first-class aesthetic. Never guilt-trip the player for taking breaks, refusing travel, declining quests, or toggling mute.

---

## 3. Canonical ID Namespace Registry (v1.0.0)

All machine-readable JSON records MUST use stable lowercase ASCII IDs matching `^[a-z0-9_]+(\.[a-z0-9_]+)+$` (or schema-specified prefix) and UTF-8 Chinese localization keys under `aria.narrative.<domain>.<id>`:

| Prefix | Domain | Primary Owner |
|---|---|---|
| `world.era.*` / `world.faction.*` / `world.lore.*` / `world.doc.*` / `world.secret.*` | World Lore, Factions, Documents, Secrets | `@worldbuilder` |
| `char.aria` / `char.ember` / `char.lyra` | Companion Profiles | `@aria-writer`, `@ember-writer`, `@lyra-writer` |
| `prop.*` | Registered Physical Props | `@creative-director` / `@systems-designer` |
| `pro.node.*` / `pro.puzzle.*` / `pro.ending.*` | Prologue Graph & Matching | `@prologue-designer` |
| `quest.world.*` | World Spine Chapters & Crossovers | `@quest-designer` |
| `quest.aria.*` / `quest.ember.*` / `quest.lyra.*` | Personal Chapters & Side Quests | `@aria-writer`, `@ember-writer`, `@lyra-writer` |
| `rel.axis.*` / `rel.stage.*` / `rel.pair.*` / `rel.rule.*` | Relationships & Group Dynamics | `@relationship-designer` |
| `rom.route.*` / `rom.scene.*` / `rom.boundary.*` | Romance & Friendship Payoffs | `@romance-designer` |
| `mort.mode.*` / `mort.state.*` / `mort.memorial.*` / `mort.fault.*` | Mortality, Rescue & Fault Matrix | `@mortality-designer` |
| `party.rule.*` / `party.scene.*` / `party.unlock.*` | Party Roster, Switching & Speaker Policy | `@party-designer` |
| `surv.profile.*` / `surv.rule.*` / `surv.recovery.*` | Local Combat & Survival AI | `@combat-behavior-designer` |
| `inter.*` | Deliberate Player Interactions (100+) | `@interaction-designer` |
| `anim.*` | Animation Briefs & Timing Sheets (60–100) | `@animation-director` |
| `life.*` | Environmental Reactions & Routines (100+) | `@companion-life` |
| `dlg.aria.*` / `dlg.ember.*` / `dlg.lyra.*` / `dlg.multi.*` | Shared Dialogue Bank (150+/char) & Multi-turn | `@dialogue-designer` |
| `dyn.tpl.*` / `dyn.mem.*` | Dynamic Quest Templates (50+) & Memory Callbacks (50+) | `@dynamic-narrative` |
| `audio.voice.*` / `audio.sfx.*` / `audio.motif.*` / `audio.amb.*` | Audio Direction, SFX Cues & Motifs | `@audio-director` |
| `slice.*` | Wave 4 Integrated Playable-on-Paper Slice | Coordinator + Wave 4 |

---

## 4. Scope Priority Levels

- **P0 (First Playable)**: Prologue (all routes + skip + portable fallback), 1st active companion recruitment, core world ch.1–2, personal ch.1–2 per companion, baseline relationship/mortality/party/survival rules, core interactions/routines/dialogue/animations/audio, and the Wave 4 playable-on-paper vertical slice.
- **P1 (Full Stories)**: Full 8-chapter world spine + multi-subset endings, all 8 personal chapters + 15–20 side quests per companion, full romance & friendship routes, full mortality grief/memorial suite, 50+ dynamic templates & callbacks, 100+ interactions, 100+ life reactions, 150+ lines/character, 60–100 animations, full audio cue sheet.
- **P2 (Extended Variants)**: Deep trio crossover banters, modded-season/rare-biome extensions, optional cloud improvisation templates, alternate late-save catch-up variants, extended festival/weather ambience.

---

## 5. Secret Truth & Reveal Dependency Matrix (Locked from Wave 1 `@worldbuilder`)

Canonical world terms & NPC anchors for Wave 2+ reuse (see `world/LORE_BIBLE.md` & `world/world_lore.json`):
- **Current Era**: Great Rift Year 74 / Second Drift Year 8 (`world.era.second_drift`).
- **Society HQ & Key Places**: 折光台 (Refraction Terrace), 灰炉镇 (Cinderhearth mining town), 便携水晶信标 (Portable Relay Crystal).
- **Factions**: 星图协会 (`world.faction.star_atlas_society`), 铁砧理事会 (`world.faction.anvil_directorate`), 提灯互助社 (`world.faction.lantern_commune`), 缄星院 (`world.faction.silent_archivum`), 拾缝商队 (`world.faction.seam_caravans`), 守炉乡老会 (`world.faction.hearth_wardens`).
- **Key Non-Companion NPCs**: 柯林 (`npc.corin_cartographer`, Aria's missing father, former East-Sector Master); 老巴伦 (`npc.elder_baron`, canonical East-Sector ferry/Hearth Warden elder); 老耿 (`npc.geng_miner`, Ember's father from Cinderhearth Pit-3, renamed from `老巴伦` per `DEC-009` / `IMM-005` to avoid cast collision); 梅姨 (`npc.aunt_mei`, Lantern Commune organizer); 老书记维斯 (`npc.archivist_ves`, Silent Archivum redaction keeper). Note: the 84-year-old copperplate portrait (`world.doc.copperplate_portrait_invoice`) depicts a pre-Rift `近似四芒星纹` motif rather than an anachronistic Society clasp (`DEC-009` / `CRIT-016`).

| Secret ID | Epistemic Layer | Initial Knowers | Solo Resolvable | Dead-Companion Policy | Linked Arcs & Reveal Hook |
|---|---|---|---|---|---|
| `world.secret.rift_true_cause` | `author_only` | `author_only`, `world.faction.silent_archivum` | `true` | Physical & carved evidence solves main mystery even with 0 surviving companions | 6-doc solo trail (`azimuth_ring_rubbing` -> `corin_redacted_margin` -> `ashforge_conduit_log` -> `nether_relay_slab` -> `thirteenth_archive_tally` -> `society_cipher_key`) -> World Spine |
| `world.secret.second_drift_trigger` | `author_only` | `author_only`, `world.faction.silent_archivum` | `true` | Physical relay & tally proof | World Spine Ch.5–8 (why the Second Drift resumed 8 years ago) |
| `world.secret.aria_father_redaction` | `author_only` | `author_only` | `true` | Physical map & camp note proof without dead-journal leak | Aria personal arc (`corin_redacted_margin`, `valley_scout_complaint`, `corin_unsent_camp_note`): Corin falsified a valley map to block speculators, causing scout sinkhole injuries |
| `world.secret.ember_hometown_conduit` | `author_only` | `author_only`, `world.faction.anvil_directorate` | `true` | Physical ledger & conduit proof | Ember personal arc (`ashforge_conduit_log`, `anvil_efficiency_pamphlet`, `lantern_commune_minutes`): automation weaponized for wage cuts + Unresting Beacon tapping pre-Rift Nether conduit |
| `world.secret.lyra_thirteenth_observer` | `author_only` | `author_only` | `false` (strict personal privacy) | `strict_no_posthumous_leak`: never revealed via dead journal if Lyra dies | Lyra personal arc (`copperplate_portrait_invoice`, `lyra_margin_contradiction`): living continuity of pre-Rift 13th Archivist |
| `world.secret.atlas_blindspot_failsafe` | `author_only` | `author_only` | `true` (partial physical seal) | Failsafe mechanics verifiable without violating Lyra's personal privacy | Lyra personal arc + World Spine: Atlas cannot answer unspoken intent/consent/future choice, extracts mundane memory on forced queries, holds dormant re-seal failsafe |
| `world.secret.sealer_faction_purge` | `author_only` | `author_only`, `world.faction.silent_archivum` | `true` | Physical seal & tally proof | World Spine internal Society fracture (`sealer_order_seal`) |
| `world.secret.public_twelve_meridians` | `public_canon` | `public_world` | `true` | N/A | Public Society standard |
| `world.secret.disputed_thirteenth_myth` | `disputed_account` | `public_world` | `true` | N/A | Folklore & competing scholars |
| `world.secret.save_local_anomaly_verified` | `save_observed` | `player` + `party_present` | `true` | Save-scoped only; never leaks across saves | Template for empirically verified modded/vanilla anomalies |
