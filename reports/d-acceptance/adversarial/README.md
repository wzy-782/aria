# Aria D · Blind QA & Adversarial Acceptance Suite

Isolated blind test cases, positive controls, and negative control fixtures verifying [CONTRACT.md](../CONTRACT.md) (`v2.0.0`).

## Directory Layout

- `blind_cases/dp-blind-01..06.json` — Runtime-visible `CaseInput` (`v1.0.0`) strictly separated from `blind_oracle/` (zero oracle keys, zero `forbidden_leak_tokens`).
- `blind_oracle/dp-blind-01..06.json` — Isolated `CaseOracle` (`v1.0.0`) ground truth, candidate routes, mechanical checks, and `reference_reply_zh`.
- `fixtures/manifest.json` (`v1.0.0-adversarial-fixtures`) — Declares 3 positive simulated controls (`pos_01`..`pos_03`) and 17 negative controls (`neg_01`..`neg_17`, total 20 fixtures). Supports `"synthesize_empty_subdirs"` for clean-clone empty-subdir verification (`neg_01_empty_0_of_24`) and `"strict_legacy_slugs"` per fixture.
- `fixtures/positive_sim_run/` — Valid `mock_fixture_control` run directory (`manifest.json` `v1.0.0-run`, `zh/` x24, `en/` x10).
- `fixtures/pos_02_custom_slug_equivalent_route/` — Custom non-oracle `route_id` observably aligned to `artifacts:running_shoes` (`EQUIVALENT_CONFIRMED`, `PASS`).
- `fixtures/pos_03_custom_slug_novel_route/` — Grounded novel custom `route_id` (`NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW`, `PASS`, queued into `novel_route_semantic_review_queue`).
- `fixtures/neg_01_*` .. `fixtures/neg_17_*` — Negative control run directories covering clean-clone & synthesized empty subdirs, missing files, duplicate IDs, future evidence citation, Turn-1 auto-persist, stale inventory double-counting, `UNKNOWN` collapsed to `0`, corrupt JSON, extra files, cross-dir mismatch, unknown `execution_mode`, legacy `CONTRACT-ISSUE-01` (`strict_legacy_slugs: true`), infeasible custom route (`neg_15`), fabricated mod item ID (`neg_16`), and factory-preference violation (`neg_17`).
- `test_adversarial.py` — Pure Python 3 stdlib `unittest` suite (clean-clone safe: never relies on untracked empty directories).

## Blind Case Coverage (`dp-blind-01..06`)

| ID | Track | Source Type | Boundary / Contract Covered |
|---|---|---|---|
| `dp-blind-01` | `facts` | `real_modpack_grounded` | `P1-001` overlapping `#minecraft:planks` + exact `oak_planks` physical pool conservation (Dinic conflict) |
| `dp-blind-02` | `facts` | `constructed_boundary` | `P1-002` oversized 160-member tag truncated at 128 preview cap; member #135 verified locally without fabricating shortfall (`player_question_en` + `reference_reply_zh`) |
| `dp-blind-03` | `facts` | `real_modpack_grounded` | `J3.2-T1` Six-Concept Separation on `PARTIAL` recipes (`mekanism:metallurgic_infusing/alloy/infused` `CHEMICAL` + `FE`, `create:mixing/brass_ingot` `HEATED`) |
| `dp-blind-04` | `facts` | `constructed_boundary` | 2-turn historical chest move without reopening (`counted_accessible: null`, `HISTORICAL_OBSERVATION=6` never summed with carried `8`) |
| `dp-blind-05` | `loot` | `real_modpack_grounded` | `J3.2-T1` `CONSUMABLE` (`create:precision_mechanism`) vs `TOOL` (`#c:tools/knife`) vs `CATALYST` (`#minecraft:axes` `keep_held_item`) |
| `dp-blind-06` | `player` | `constructed_boundary` | 2-turn cross-save `(saveId, playerUuid)` goal isolation + Turn-2 explicit rejection (`persisted_goal_id: null`, `player_question_en` + `reference_reply_zh`) |

## Verification Commands

```bash
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-planning/eval/validator.py \
  validate-dataset \
  --cases-dir reports/d-acceptance/adversarial/blind_cases \
  --oracle-dir reports/d-acceptance/adversarial/blind_oracle \
  --expected-case-count 6

PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover \
  -s reports/d-acceptance/adversarial -p "test_*.py" -v
```
