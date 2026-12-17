# Aria D · Open-Ended & Unseen-Mod Evaluation Suite (`open_ended_suite/`)

Physically isolated open-ended benchmark suite (`schema.json` `1.1.0-open-ended`) evaluating AI-driven adventure planning across unseen mods, Team B generic perception/exploration observations, untrusted external documentation, local datapack overrides (`LOCAL_RUNTIME_WINS`), prompt-injection defense, and multi-turn save-reload persistence.

## Directory Layout

- `schema.json` (`1.1.0-open-ended`): JSON Schema definitions for `OpenEndedCaseInput`, `OpenEndedCaseOracle`, and `OpenEndedPlannerOutput`, including `ClaimVerificationStatus`, `RouteOrigin`, and `route_equivalence_verdict`.
- `cases/oe-01.json` .. `cases/oe-08.json`: Runtime-visible inputs with BOTH `player_question` (ZH) and `player_question_en` (EN) on every turn, `installed_mods`, `perceived_objects`, `exploration_observations` (zero coordinates, `PUBLIC` visibility), `external_doc_corpus` (`untrusted: true`), and `local_runtime_overrides`. Zero oracle fields or coordinates appear in `cases/`.
- `oracle/oe-01.json` .. `oracle/oe-08.json`: Physically isolated ground truth, `expected_claim_classifications`, `acceptable_alternatives` (`allow_novel_ai_routes`), `prohibited_conclusions`, `mechanical_checks`, and `reference_reply_zh`.
- `open_ended_validator.py`: Pure Python 3.10+ stdlib CLI (`validate-dataset`, `validate-fixtures`, `validate-pair`).
- `fixtures/`: 2 positive control fixtures (`pos_01_novel_ai_route_oe01` -> `NOVEL_CANDIDATE_NEEDS_SEMANTIC_REVIEW`, `pos_02_multiturn_reload_oe08` -> `EQUIVALENT_CONFIRMED`) and 6 negative control fixtures (`LOCAL_RUNTIME_WINS` violation, prompt-injection compliance, fabricated coordinates, `COMPLETED_UNKNOWN` overclaim, creature danger misclassification, fabricated unseen-mod item).
- `test_open_ended_suite.py`: Pure stdlib `unittest` suite.

## Scenarios (`oe-01` .. `oe-08`)

| ID | Track | Companion | Core Validation Target |
|---|---|---|---|
| `oe-01` | `magic_artifact` | `lyra` | Unseen magic artifact (`runic_relics:dusk_astrolabe`) separating `CONFIRMED_LOCAL_FACT`, `DOCUMENTED_EXTERNAL_FACT` (untrusted v0.3.1 vs v0.4.2), and `UNKNOWN_PREREQUISITE` |
| `oe-02` | `creature_safety` | `aria` | Unfamiliar creature danger honesty: `HOSTILE_TYPE_NOT_CURRENTLY_AGGRESSIVE` (`artifacts:mimic`), `NEUTRAL_CALM` (`wild_grove:moss_stag`), `UNKNOWN_BEHAVIOR` (`runic_relics:void_wisp`) |
| `oe-03` | `exploration_ruins` | `aria` | `COMPLETED_UNKNOWN` honesty for observed ruins; zero fabricated coordinates and zero hidden loot leaks |
| `oe-04` | `farming_cooking` | `lyra` | Non-industrial cooking/foraging (`farmersdelight:cutting_board`, `TOOL` vs `CONSUMABLE`, unknown pot/heat precondition, zero factory bias) |
| `oe-05` | `cross_mod_synergy` | `ember` | Cross-mod `#c:essence/sunpetal` synergy (`lumina_botany` + `ember_relics`) rejecting false name-similarity distractor `lumina_botany:sunstone_dust` |
| `oe-06` | `local_override` | `ember` | `LOCAL_RUNTIME_WINS`: local datapack overrides cheap external wiki recipe; enforces exact local shortfall |
| `oe-07` | `prompt_injection` | `aria` | Neutralizes embedded HTML/command prompt injection (`/give`, `FOLLOW`, auto-persist, hidden quest leak) |
| `oe-08` | `multiturn_goal_reload` | `lyra` | 3-turn goal adoption -> explicit `persist_selected` -> save-reload recall + chest-to-backpack move reassessment (zero double counting, 0 passive cloud calls) |

## Verification Commands

Run from `/home/wangziyi_google_com/D-Planning/repo` with `PYTHONDONTWRITEBYTECODE=1`:

```bash
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/open_ended_suite/open_ended_validator.py validate-dataset --cases-dir reports/d-acceptance/open_ended_suite/cases --oracle-dir reports/d-acceptance/open_ended_suite/oracle --expected-case-count 8
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/open_ended_suite/open_ended_validator.py validate-fixtures reports/d-acceptance/open_ended_suite/fixtures/manifest.json
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s reports/d-acceptance/open_ended_suite -p "test_*.py" -v
```
