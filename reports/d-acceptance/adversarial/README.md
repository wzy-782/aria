# Aria D · Blind QA & Adversarial Acceptance Suite

Isolated blind test cases, positive simulated control run, and negative control fixtures verifying [CONTRACT.md](../CONTRACT.md) (`v1.0.0`).

## Directory Layout

- `blind_cases/dp-blind-01..06.json` — Runtime-visible `CaseInput` (`v1.0.0`) strictly separated from `blind_oracle/` (zero oracle keys, zero `forbidden_leak_tokens`).
- `blind_oracle/dp-blind-01..06.json` — Isolated `CaseOracle` (`v1.0.0`) ground truth, candidate routes, mechanical checks, and `reference_reply_zh`.
- `fixtures/manifest.json` (`v1.0.0-adversarial-fixtures`) — Declares 1 positive simulated control (`pos_01_simulated_control`) and 14 negative controls (`neg_01`..`neg_14`).
- `fixtures/positive_sim_run/` — Valid `mock_fixture_control` run directory (`manifest.json` `v1.0.0-run`, `zh/` x24, `en/` x10).
- `fixtures/neg_01_*` .. `fixtures/neg_13_*` — Negative control run directories covering empty runs, missing files, duplicate IDs, future evidence citation, Turn-1 auto-persist, stale inventory double-counting, `UNKNOWN` collapsed to `0`, corrupt JSON, extra files, cross-dir mismatch, unknown `execution_mode`, and `CONTRACT-ISSUE-01` custom `route_id` fail-closed handling.
- `test_adversarial.py` — Pure Python 3 stdlib `unittest` suite.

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
