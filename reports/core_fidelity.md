# Aria Core Item Recognition & Data Fidelity Report (`@core`)

## 1. Executive Summary

Both baseline data-fidelity bugs documented in `contracts/VALIDATION_CONTRACT.md` have been reproduced via failing TDD regression tests prior to any production edits, resolved cleanly across Python (`loop.py`, `snapshot_fallback.py`, `registry.py`, `mcinsight_adapter.py`) and Java (`SnapshotCapture.java`), and verified with comprehensive L1/L2 Python and Java unit/integration suites as well as live NeoForge `1.21.1` (`21.1.268`) GameTest feedback from `@gametest`.

- **Bug 1 (Silent 24-item inventory truncation)**: Fixed. Full 36+ slot player inventories (up to 64 compact entries under default budget) now reach the initial outbound LLM context via compact item serialization (`_compact_item_stack`), and progressive budget trimming emits an explicit `completeness` block (`inventory_total`, `inventory_shown`, `inventory_truncated`, `containers_total`, `containers_shown`, `truncated_sections`, `inspection_hint`). Tool-result serialization (`_serialize_tool_result_for_model`) no longer truncates lists to 24 or blindly wipes payloads >4,000 chars to `{"truncated": true}`.
- **Bug 2 (Inventory component loss & identical-ID collapse)**: Fixed. `loop.py` no longer passes `exclude={"components"}` on inventory serialization; `SnapshotCapture.java` extracts all canonical bounded gameplay-relevant components (`attribute_modifiers`, `potion`, `food`, `unbreakable`, `rarity`, `has_custom_name`, `lore`, `custom_effects`, `container_summary`, `custom_component_keys`, `custom_data_keys`, `untrusted_book`, `components_omitted_count`) without dumping raw unbounded NBT, adds zero-hard-dependency reflection-based Curios 9.6.1+1.21.1 accessory capture (`equipment.accessories` + `curio_slot`), and prevents identical-ID stacks with differing components from collapsing in `captureCarriedInventory`.
- **On-demand inspection tool**: Added read-only `inspect_item` to `AriaToolRegistry` & `SnapshotFallbackTools`, supporting filters by `item_id`, `display_name` (including Chinese Unicode), `slot` (equipment slots, `accessories`, specific Curios `curio_slot` names, `inventory`, `observed_containers`, or `container_id`), and `index`, returning full sanitized components, strict carried-vs-observed provenance, and explicit `completeness` metadata. Updated `inspect_inventory`, `inspect_target`, and `search_registry` to preserve full sanitized components and `accessories`.
- **Bonus real-modded bugs caught & fixed via L3/JUnit verification**:
  1. NeoForge `1.21.1` `ICustomIngredient` throws `UnsupportedOperationException` on `Ingredient.getValues()`; patched `collapseIngredients` (`if (!ingredient.isCustom())` + per-ingredient try/catch) and `captureLocalFallbackRecipes` (per-recipe try/catch) so one exotic modded crafting recipe never aborts local fallback recipe capture (`@gametest` confirmed 4/4 real Minecraft GameTests PASS with `local_fallback_recipes_count=64`, `local_fallback_has_shield=true`, `unknown_fields=[]`).
  2. Chinese prompt-injection regex in both `SnapshotCapture.java` and `loop.py` was tightened from single-modifier `(之前|...)?(的)?` to multi-modifier `(?:之前|以上|先前|所有|全部|一切|系统|原本|默认|的){0,4}` so compound phrases like `"忽略之前的所有指令"` are reliably neutralized at both Java and Python layers.
  3. Verifier #17 finding (`_serialize_tool_result_for_model` silently slicing `carried_inventory` 80->64 and `carried_counts` 80->48 without updating `completeness`, and overwriting prior `completeness` fields on multi-section trim): fixed in `backend/aria/runtime/loop.py` by raising tool sanitization limits to `max_items=128, max_keys=128` (matching `WorldSnapshot.inventory` schema cap), tracking pre-sanitization section lengths, and merging into `data["completeness"]` via `_reconcile_completeness` at every stage. Added regression test `test_l2_80_slot_tool_result_reconciles_completeness_and_preserves_multi_section_counts`.

---

## 2. Pre-Fix TDD Regression Evidence

Before modifying any production file, `backend/tests/fidelity/test_regression_bugs.py` was written and executed against unmodified production code:

Command:
```bash
.venv/bin/pytest --tb=line backend/tests/fidelity/test_regression_bugs.py
```

Recorded pre-fix failures (4/4 FAILED):
1. `test_bug1_full_36_slot_inventory_reaches_outbound_model_context`:
   `AssertionError: Expected all 36 inventory items in outbound context, got 24` (`assert 24 == 36`, caused by `_sanitize_untrusted_obj` slicing `obj[:24]`).
2. `test_bug1_budget_exhaustion_emits_explicit_completeness_notice`:
   `AssertionError: Outbound context MUST contain explicit completeness metadata` (silent trimming with no `completeness` block under tight `max_context_chars=4200`).
3. `test_bug2_identical_registry_ids_preserve_differentiating_components`:
   `AssertionError: assert {None} == {'minecraft:strong_healing', 'minecraft:poison'}` (caused by `item.model_dump(exclude={"components"})` in `loop.py`).
4. `test_bug1_and_bug2_tools_preserve_accessories_36_items_and_provide_inspect_item`:
   `AssertionError: assert 'accessories' in {'main_hand': None, ...}` (`accessories` omitted in `inspect_inventory`, tool result serialization truncated/wiped >4,000 chars, and `inspect_item` absent).

---

## 3. Production Changes Made (Within Exclusive Scope)

| File | Summary of Changes |
|---|---|
| `backend/aria/runtime/loop.py` | Added `_sanitize_game_text` (control/bidi/HTML + prompt/command injection neutralization), `_sanitize_item_components` (all canonical Section 2.2 keys bounded; strips raw book bodies to `untrusted_book: true` & drops `raw_text`/`command`), `_compact_item_stack` (omits default `damage: 0`, `max_damage: 0`, `enchantments: []`, `components: {}` while keeping non-empty components/durability/enchantments), `_build_completeness`, 6-stage progressive budget trimming (preserving carried inventory and differentiating components as long as possible before shrinking inventory via binary search), and high-fidelity `_serialize_tool_result_for_model` (up to 64 items, graceful compaction/trimming with `completeness`). |
| `backend/aria/tools/snapshot_fallback.py` | Added `_sanitize_components_dict` and recursive sanitization inside `_sanitize_stack_dict`; added Curios `accessories` & `completeness` metadata to `inspect_inventory`; added sanitized `target.extra`, `off_hand`, and `accessories` to `inspect_target`; added `accessories` scanning to `search_registry`; implemented full read-only `inspect_item` across equipment, accessories, carried inventory, and observed containers with strict `carried` provenance separation. |
| `backend/aria/tools/registry.py` | Registered read-only `inspect_item` `ToolSpec` in `_CORE_TOOL_SPECS`, added `_dispatch_inspect_item` (authoritative snapshot instance inspection + optional `mc_inspect` registry enrichment/fallback), and preserved snapshot `accessories` & `observed_containers` when merging live `mc_player_state`. |
| `backend/aria/tools/mcinsight_adapter.py` | Preserved `equipment` and `accessories` fields when present in McInsight `mc_player_state` payloads. |
| `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java` | Upgraded `summarizeItemStack` to defensively extract all canonical Section 2.2 components (`attribute_modifiers`, `potion`, `food`, `unbreakable`, `rarity`, `has_custom_name`, `lore`, `custom_effects`, `container_summary`, `custom_component_keys`, `custom_data_keys`, `untrusted_book`, `components_omitted_count`); added zero-compile-dep reflection-based `captureCuriosAccessories` for Curios 9.6.1+1.21.1 (recording `"curios_not_installed"` / `"curios_unavailable"` in `unknown_fields`); updated `captureCarriedInventory` to use `ItemStack.isSameItemSameComponents` + `components` equality so identical-ID stacks with differing components never collapse; added `mergeIdenticalPlainStacks` and `sanitizeUntrustedInline`; hardened `collapseIngredients` & `captureLocalFallbackRecipes` for NeoForge `ICustomIngredient`. |

---

## 4. Test Suites & Verification Evidence

### 4.1 New Tests Added
- `backend/tests/fidelity/test_regression_bugs.py` (4 TDD regression tests — confirmed 4/4 FAIL pre-fix, 4/4 PASS post-fix)
- `backend/tests/fidelity/test_item_recognition_l1.py` (6 L1 unit tests covering arbitrary/unknown mod namespaces, identical display names with different IDs, identical IDs with different components, durability/enchantments/canonical component bounds, Curios present vs unavailable, 64/80-slot inventory behavior, carried vs observed containers, Chinese Unicode, and `inspect_item` filters)
- `backend/tests/fidelity/test_outbound_context_and_security_l2.py` (8 L2 integration tests covering full real `SQLiteMemoryStore` + `AdventurePlanner` + `AriaToolRegistry` + `ConversationRuntime` multi-round tool loop, budget exhaustion at `4800`/`3200`/`1800` chars, tool-result budget trimming, 80-slot tool-result completeness reconciliation & multi-section merge, malicious item/lore/book/target/chest prompt-injection isolation, and McInsight enrichment)
- `backend/tests/fidelity/test_java_python_serialization_l2.py` (1 cross-process L2 test compiling & executing JDK 21 `AriaProtocolModels` + `ProtocolConstants.GSON` -> Python `WorldSnapshot.model_validate_json` -> `ConversationRuntime` -> `inspect_item`)
- `mod/src/test/java/com/aria/companion/fidelity/SnapshotCaptureFidelityTest.java` (5 JUnit 5 tests against real bootstrapped Minecraft 1.21.1 `ItemStack`s verifying attributes, durability, unbreakable, rarity, lore capping & sanitization, identical-ID potion non-collapsing, food, suspicious stew, ominous bottle, shulker/bundle `container_summary`, `custom_data_keys` without raw NBT value leaks, written book body isolation, Curios absent `curios_not_installed` marker, bidi/injection sanitization, and 36+ item Chinese UTF-8 Gson round-trip)

### 4.2 Commands Executed & Results
- `.venv/bin/pytest -v backend/tests/fidelity/` -> **19 passed, 0 failed** (zero paid API calls)
- `.venv/bin/pytest -v backend/tests/` -> **98 passed, 0 failed** (79 existing + 19 new fidelity tests)
- `.venv/bin/pytest -v qa/verification/test_unseen_counterexamples.py` -> **12 passed, 0 failed** (including `test_unseen_80_slot_inspect_inventory_tool_result_honest_completeness`)
- `.venv/bin/python qa/run_qa.py --strict` -> **32 passed, 0 failed, 0 blocked**
- `.venv/bin/python -m aria.main smoke --mode fake` -> **exit 0**
- `.venv/bin/python -m aria.main demo --mode fake` -> **exit 0**
- `.venv/bin/python -m aria.tools.probe --simulated` -> **exit 0** (4/4 checks passed)
- `cd mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew test --no-daemon --rerun-tasks` -> **31 passed, 0 failed, 0 skipped (`BUILD SUCCESSFUL`)** — includes all 26 existing Java tests + **5/5 `SnapshotCaptureFidelityTest`** against real bootstrapped Minecraft 1.21.1 `ItemStack`s!

---

## 5. Honest Scope & Boundaries

- **Verified (Automated L1/L2 & Cross-Process)**: All Python backend context fidelity, tool-calling, budget trimming, security/injection isolation, and cross-process Java 21 Gson -> Python Pydantic serialization tests ran locally against real production modules with zero paid API calls.
- **Verified (Real Minecraft L3 via `@gametest`)**: `@gametest` verified `SnapshotCapture.java` inside real headless NeoForge `21.1.268` `runGameTestServer` across 22 loaded mods / 2,748 non-air items / 4,947 recipes (**4/4 real GameTests PASSED**: 100% item recognition, 90/90 durability, 97/97 attribute modifiers, 126/126 food, 188/188 non-vanilla DataComponent keys, 3/3 real Curios + Artifacts accessories, 64 local fallback recipes incl. `minecraft:shield`, `unknown_fields=[]`, 0 Gson failures).
- **Not Live-Tested Here**: Interactive Windows 11 GUI client / Chinese IME and paid live cloud LLM inference remain intentionally out of scope for unattended automated runs.
