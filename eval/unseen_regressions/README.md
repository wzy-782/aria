# Aria Unseen Optimization Regression Suite (`eval/unseen_regressions/`)

This directory holds **9 brand-new unseen offline regression scenarios** (`unseen_regression_scenarios_v1.json`) authored strictly separately from the frozen 60-scenario benchmark dataset (`eval/datasets/scenarios_v1.json`).

## Anti-Overfitting Guarantees
- **Zero modifications to frozen files**: `eval/datasets/scenarios_v1.json` (SHA-256 `e729214feee83a9416068c2ab78b3261335ea260695f49ada45858bacddc60b0`) and `eval/metrics.py` are strictly untouched.
- **Completely fresh identities & namespaces**: All scenarios use fresh opaque save IDs (`world-slot-7101` .. `world-slot-7109`), fresh player UUIDs, fresh pack ID (`unseen_pack_aurora_1_21_1`), and unseen modded namespaces (`auroracraft`, `clockworkia`, `sylvanforge`, `deepdelve`, `runebound`, `hearthcook`, `aetherium`, `crystalway`).
- **General architectural coverage**:
  - `unseen-opt-01`: `CONF-1` — Targeted refusal of End portal preserves endorsed local shield upgrade across 3 turns.
  - `unseen-opt-02`: `CONF-2` — Pre-seeded canonical constraints (`value == key_suffix`, `value == "true"`) honored while `value == "inactive"` stays disabled.
  - `unseen-opt-03`: `CONF-3` — Distinct identical-ID potions and Curios accessories preserved in SQLite facts and planner evidence.
  - `unseen-opt-04`: `CONF-4` — Vanilla held pickaxe + self-describing modded food triggers zero failed tools and concise reply.
  - `unseen-opt-05`: `CONF-4` — Player-mentioned and held modded items outrank passive bag items regardless of hash tie-break order.
  - `unseen-opt-06`: `CONF-5` — Context deduplication eliminates premature `memory` truncation while preserving historical container recall.
  - `unseen-opt-07`: `CONF-6` — Looted enchanted armor/weapon triggers feasible `equip_upgrade` while unverified modded relics are not prematurely equipped.
  - `unseen-opt-08`: `CONF-6` — Peaceful empty hand does not nag weapon equip, while low-durability pickaxe (`16/1561`) triggers an exact durability warning.
  - `unseen-opt-09`: `CONF-7` — Explicit `snapshot.unknown_fields` surfaces honestly in visible Chinese dialogue.

## Running
```bash
.venv/bin/pytest -v backend/tests/optimization/
```
