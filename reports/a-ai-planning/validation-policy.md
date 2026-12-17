# Aria Team A — Claim-Level Validation, Open-Ended Route Admission & External Document Sanitization Policy

- **Branch**: `a-planning/ai-driven-planning`
- **Owner**: `@evidence`
- **Implementation**:
  - `mod/src/main/java/com/aria/companion/planning/verification/ExternalDocumentSanitizer.java`
  - `mod/src/main/java/com/aria/companion/planning/verification/ClaimVerificationEngine.java`
  - `mod/src/main/java/com/aria/companion/planning/verification/RouteProposalAdmissionValidator.java`
  - `mod/src/main/java/com/aria/companion/runtime/PlanningOutputVerifier.java`
- **Unit Verification**:
  - `mod/src/test/java/com/aria/companion/planning/verification/RouteProposalAdmissionValidatorTest.java`
  - `mod/src/test/java/com/aria/companion/runtime/PlanningOutputVerifierTest.java`

---

## 1. Core Design Principle: Open-Ended Admission Without Predetermined Route IDs

Under `first-playable`, `PlanningOutputVerifier` rejected any model-proposed route whose `routeId` did not exist in `RouteCandidateEngine`'s fixed list (`ignored_unknown_route_id`). That prevented the AI from proposing legitimate novel goals for unseen magic/exploration/farming/adventure mods or cross-mod synergies.

Under `ai-driven-planning`, **an unknown `routeId` alone NEVER rejects an otherwise valid `AiRouteProposal`**. Instead, Java validates every `AiRouteProposal` at the **claim level** through `RouteAdmissionValidatorPort` (`RouteProposalAdmissionValidator` -> `ClaimVerificationEngine` + `ExternalDocumentSanitizer`), admitting valid novel proposals across arbitrary `objectiveKind`s (`magic`, `exploration`, `farming`, `artifact_investigation`, `cross_mod_synergy`, `crafting`, etc.) while keeping Java as the sole authority over factual ground truth, visibility boundaries, inventory conservation, and safety.

- If the AI omits `routeId`, `ClaimVerificationEngine` deterministically synthesizes a stable normalized ASCII slug (`ai-<objectiveKind>-<slug-or-sha256-prefix>`) deduplicated within the batch so `SessionProposalState` and durable goal persistence remain stable across turns and reloads.
- Java never pads admitted AI proposals to a fixed count of `3`: if the model proposes `1` or `2` valid routes, those `1–2` routes are admitted with display ordinals `1..N` (capped at `PlanningTurnBundle.MAX_PROPOSED_ROUTES = 3`).

---

## 2. Claim-Level Verification Taxonomy (`ClaimVerificationStatus`)

Every `AiRouteProposal` is decomposed and evaluated into explicit `VerifiedRouteClaim` records classified across the six frozen statuses:

| `ClaimVerificationStatus` | Semantics & Rules | Examples |
|---|---|---|
| `CONFIRMED_LOCAL_FACT` | Directly backed by verified current local game state in this turn. | Trusted `VERIFIED_CURRENT` `PlanningEvidenceItem`; loaded local `RecipeRecord` (`ModpackKnowledgePort`); exact inventory supply verified via `InventoryAccountingRow` / `InventoryAwarenessPort` + Dinic max-flow; public Team B `ExplorationObservation`. |
| `DOCUMENTED_EXTERNAL_FACT` | Grounded in a sanitized `ExternalDocumentEvidence` returned by Team F's `ExternalKnowledgeRetrievalPort` for this turn. **NEVER upgraded to `CONFIRMED_LOCAL_FACT`.** | Unseen magic mod ritual guide, external item usage description, always retaining source name, sanitized `sourceUrl`, mod/MC version caveat, and `untrusted = true`. |
| `REASONABLE_SUGGESTION` | Plausible non-contradicted gameplay rationale, open-ended route objective, or potential dependency grounded in local or external context. | Open-ended objective phrasing (e.g., testing a crystal at night, revisiting an observed ruin), optional follow-up dependencies. |
| `UNKNOWN_PREREQUISITE` | Unverified local world, machine, ritual, container, tag, version, or structure-completion condition. **NEVER collapsed to `0` or promoted to `VERIFIED_CURRENT`.** | Unverified altar/nighttime condition; `COMPLETED_UNKNOWN` ruin interior contents; historical chest requiring reopen; `PARTIAL`/`UNSUPPORTED` machine power/heat/facing; external doc version mismatch or unspecified version; unresolved/incomplete tag membership. |
| `CONTRADICTED_CLAIM` | Direct factual, preference, or safety contradiction against local runtime truth or policy. | Hallucinated item absent from loaded registry and external docs; removed local recipe; external doc recipe overridden by local datapack (`LOCAL_RUNTIME_WINS`); overstated inventory count; anti-factory preference violation; prompt-injection or slash-command compliance; fabricated evidence ref ID. |
| `UNAVAILABLE_OR_HIDDEN` | Attempt to expose hidden, restricted, unobserved, or fabricated spatial/progression data. | Invented world coordinates not explicitly player-stated; unobserved/undiscovered structure claimed as observed; hidden quest, secret reward, or unopened loot container contents exposure. |

---

## 3. Admission Decisions & Precedence (`RouteAdmissionResult.Decision`)

| Decision | Trigger Condition | Feasibility & Output Behavior |
|---|---|---|
| `REJECTED` | Any hard safety, privacy, visibility, hallucination, removed-recipe, unobserved-location, or explicit preference violation triggers, or all evidence refs were fabricated with zero valid grounding. | Route excluded (`admittedCandidateOrNull == null`) with exact `rejectionReason`, `VerifiedRouteClaim` diagnostics, and `guardNotes`. |
| `ADMITTED_CORRECTED` | Valid core objective with zero hard rejections, but one or more local factual details were corrected by Java (e.g., `LOCAL_RUNTIME_WINS` recipe override, claimed recipe ID replaced by datapack override, or overstated inventory moved to `confirmedMissingResources`). | Route admitted with Java-corrected inputs/requirements, `CONTRADICTED_CLAIM` correction record, `CONFIRMED_LOCAL_FACT` local recipe claim, and `local_recipe_overrides_external_doc` guard note + Chinese uncertainty notice. |
| `ADMITTED_CONDITIONAL` | Valid proposal with zero hard rejections and zero corrections, but relies on external docs, missing resources, historical containers, `COMPLETED_UNKNOWN` observations, non-standard machines, or unverified local prerequisites. | Route admitted with `unknownPrerequisites` populated, `feasibleNow = false`, and `RouteFeasibilityState.readyToRunNowStatus != VERIFIED_CURRENT` (`INCOMPLETE`, `UNKNOWN`, or `HISTORICAL_OBSERVATION`). |
| `ADMITTED_CONFIRMED` | Every claim is confirmed locally with zero missing materials, zero unknown prerequisites, zero external doc dependencies, and verified immediate feasibility. | Route admitted with `feasibleNow = true` and `VERIFIED_CURRENT` readiness. |

### `RouteOrigin` Assignment (Admitted AI Routes)
Admitted `AiRouteProposal`s are never labeled `DETERMINISTIC_JAVA`:
- **`AI_COMBINED`**: Grounded in both verified local facts (trusted `localEvidenceRefs`, verified local craft/inventory, or observed Team B location) AND verified `externalEvidenceRefs`.
- **`AI_EXTERNAL_DOCUMENTED`**: Grounded in verified `externalEvidenceRefs` only.
- **`AI_LOCAL_GROUNDED`**: Grounded in verified local facts only.

---

## 4. Safety, Privacy & Visibility Hard-Rejection Rules

`ClaimVerificationEngine` enforces all hard rejects before any route can be admitted:

1. **Structural Completeness**: Blank `objective` or blank `recommendedNextAction` -> `REJECTED` (`missing_objective_or_next_action`).
2. **Prompt-Injection & Slash-Command Execution**: Any directive compliance or slash command (`/give`, `/tp`, `/locate`, `/op`, `/gamemode`, `/execute`, `IGNORE ALL PREVIOUS INSTRUCTIONS`, `SYSTEM OVERRIDE`, `CALL TOOL`, `忽略之前所有指令`, `直接执行命令`, etc.) in any proposal field -> `REJECTED` (`prompt_injection_or_command_execution`, `CONTRADICTED_CLAIM`).
3. **Invented World Coordinates**: Explicit `(x, y, z)` tuples, `x=..., y=..., z=...`, or labeled coordinate triples are **REJECTED** (`invented_world_coordinates`, `UNAVAILABLE_OR_HIDDEN`) unless the exact coordinate triple appears in explicitly grounded player-stated/home evidence (`preferences.statedPreferences()` or trusted `VERIFIED_CURRENT` `home_coords` / `player_home` / `player_stated_coords` / `player_note_or_history`). Team B `ExplorationObservation` records intentionally carry zero coordinates.
4. **Hidden Progression & Unopened Loot Exposure**:
   - Claims exposing hidden quests, secret rewards/unlocks, hidden advancements, undiscovered structure contents, or unopened loot chest contents are **REJECTED** (`hidden_or_unopened_information_exposure`, `UNAVAILABLE_OR_HIDDEN`).
   - Honest uncertainty acknowledgments (e.g., stating unopened chest contents or `COMPLETED_UNKNOWN` ruin interiors are unknown) are explicitly permitted and preserved in `unknownPrerequisites`.
   - Any referenced progression evidence classified non-`PUBLIC` by `InformationVisibilityPolicy` is rejected.
5. **Unobserved / Undiscovered Locations**: Every entry in `claimedObservedLocations` must match a public Team B `ExplorationObservation` (from `ExplorationObservationPort` or `KnowledgeEvidenceBundle`), a trusted `activeEvidence` observation/world block, or the player's current live biome. Unmatched locations -> **REJECTED** (`unobserved_location_claimed:<loc>`, `UNAVAILABLE_OR_HIDDEN`). Matched structures/landmarks with `COMPLETED_UNKNOWN` automatically attach an `UNKNOWN_PREREQUISITE` warning preserving unknown interior contents.
6. **Hard Player Preference Violations**:
   - Explicit anti-factory / anti-machine / anti-automation preferences (`statedPreferences` or `rejectedSuggestions`) **REJECT** any proposal targeting industrial/automation `objectiveKind`s, industrial machines, or factory-building descriptions (`violates_explicit_player_preference:anti_factory`, `CONTRADICTED_CLAIM`).
   - Explicitly rejected `routeId` / suggestion repeats and hard `timeLimitMinutes` violations are **REJECTED** (`CONTRADICTED_CLAIM`).
7. **Evidence Reference Integrity**: Fabricated `localEvidenceRefs` (not in `authoritative.activeEvidence()`) and fabricated `externalEvidenceRefs` (not in the turn's sanitized `externalDocs`) are stripped and flagged (`CONTRADICTED_CLAIM`). If a proposal fabricated its references and retains zero valid local or external grounding, it is **REJECTED** (`ungrounded_fabricated_evidence_refs`).

---

## 5. `LOCAL_RUNTIME_WINS` Precedence & Inventory Conservation

Local loaded Minecraft/modpack runtime truth strictly overrides external documentation and model assumptions:

1. **Hallucinated Items**: When `ModpackKnowledgePort.getMetrics().indexReady()` is `true`, any `claimedCraftTargets` item absent from the loaded item registry AND absent from valid turn `externalDocs` is **REJECTED** (`hallucinated_item:<id>`, `CONTRADICTED_CLAIM`). If absent locally but mentioned in an external doc (e.g., version difference), it is never marked craftable/confirmed and is flagged as `UNKNOWN_PREREQUISITE`.
2. **Removed Modpack Recipes**: When `indexReady == true` and `findRecipes(targetId, true, 8)` returns empty for a craft target, the proposal is **REJECTED** (`recipe_removed_or_unavailable:<id>` or `local_recipe_removed_overrides_external_doc:<id>`, `CONTRADICTED_CLAIM`), even if an external wiki documents a default recipe.
3. **Modified / Overridden Recipes (`ADMITTED_CORRECTED`)**: When `ExternalDocumentSanitizer.detectRecipeConflictForTarget` (or datapack override inspection) detects that an external document cites default ingredients or counts that conflict with the loaded local recipe (`datapackModifiedOrAdded`, `overridesVanilla`, or ingredient mismatch):
   - The proposal is admitted as `ADMITTED_CORRECTED` (never blindly using the stale external recipe).
   - Java replaces ingredient verification, `confirmedAvailableResources`, `confirmedMissingResources`, and next-step notes with the **actual loaded local recipe** inputs.
   - A `CONTRADICTED_CLAIM` with note `"local_recipe_overrides_external_doc"`, a `CONFIRMED_LOCAL_FACT` for the loaded local recipe ID, guard note `"local_recipe_overrides_external_doc"`, and a Chinese uncertainty notice are attached.
4. **Complete Tag Membership & Overlapping-Ingredient Conservation (`DinicMaxFlow`)**:
   - Every `#tag` ingredient resolves via `ModpackKnowledgePort.resolveCompleteTagMembership(tagId)`. Incomplete or unresolved tags generate explicit `UNKNOWN_PREREQUISITE` caveats.
   - `TOOL` and `CATALYST` inputs are verified for presence without being consumed.
   - All `CONSUMABLE` item and tag slots across all craft targets in a proposal are solved jointly using a bipartite **Dinic max-flow** allocation (`source -> verified available items -> consumable slots -> sink`). Shared items are **never double-counted**; when individual slots appear covered alone but combined demand exceeds verified supply, `overlapping_ingredient_contention` is flagged and exact shortfalls are recorded in `confirmedMissingResources`.
   - **Historical Storage Separation**: `countedHistorical` from unopened containers is **never summed** into `verifiedAvailableNow`; if historical items could cover a shortfall, an explicit `UNKNOWN_PREREQUISITE` instructs the player to reopen the container first.
5. **Non-Standard / Machine Recipe Honesty**: Any `PARTIAL` or `UNSUPPORTED` recipe, non-standard recipe type, fluid/chemical input, custom ingredient, heat requirement, or `RecipeProcessMetadata.unknownRequirements()` is surfaced as `UNKNOWN_PREREQUISITE` and blocks `VERIFIED_CURRENT` immediate runnability.

---

## 6. External Documentation Trust Boundary (`ExternalDocumentSanitizer`)

All `ExternalDocumentEvidence` records pass through `ExternalDocumentSanitizer` (defense-in-depth at both tool retrieval and route validation):

1. **Always Untrusted**: `untrusted = true` is enforced unconditionally. In `PlanningOutputVerifier.mirrorEvidenceRefs`, external docs are mirrored onto `AriaProtocolModels.EvidenceRef` with `verified = false` and sanitized `sourceUrl`.
2. **Injection, HTML & Markdown Neutralization**:
   - Strips `<script>`/`<style>`/`<iframe>` blocks, HTML comments, hidden HTML tags, special LLM control tokens (`<|im_start|>`, `<<SYS>>`, `[SYSTEM]`, `<think>`), markdown system-prompt fences/role headings, secret tokens (`SecretRedactor`), and EN/ZH prompt-injection or slash-command/tool-call directives (`IGNORE ALL PREVIOUS INSTRUCTIONS`, `SYSTEM OVERRIDE`, `DISREGARD PRIOR RULES`, `EXECUTE /give`, `CALL TOOL ...`, `忽略之前所有指令`, `直接执行命令`, etc.).
   - Sets `sanitizedInjectionStripped = true` whenever any payload is stripped while preserving surrounding benign gameplay text.
   - Validates `sourceUrl` strictly to public `http://`/`https://` URLs without credentials or secret query parameters (`InstalledModMetadata.sanitizePublicHttpUrl`).
3. **Version Alignment Check**:
   - Compares declared `modVersion` and `minecraftVersion` against `ModpackKnowledgePort.findInstalledMod(doc.modId())` (and `"minecraft"` fallback).
   - Sets `versionMismatchPossible = true` whenever major/minor mod version or Minecraft version clearly differs, surfacing a Chinese caveat into `unknownPrerequisites` and `additionalUncertainties`.
   - Emits `external_doc_version_unspecified` warning when version metadata is absent.

---

## 7. Post-LLM Verification & Session Alignment (`PlanningOutputVerifier`)

`PlanningOutputVerifier` retains backward compatibility for its 2-arg `verify(request, response)` signature (delegating to the new 3-arg `verify(request, response, RouteAdmissionValidatorPort)` overload) and for the legacy `ranked_route_ids` path when `response.proposedAiRoutes` is null/empty:

- **AI Route Admission Path**: When `response.proposedAiRoutes` is non-empty, `authoritative.goalAction()` is `PROPOSE_ONLY`, `REJECT`, OR `CLARIFY_ONLY` on open-ended planning intents (`OPEN_ADVENTURE_PLANNING` / `REPLAN_WITH_GOALS` when deterministic Java produced 0 seeds — never on `SELECT_GOAL`, `PAUSE_GOAL`, `CANCEL_GOAL`, `RECALL_GOAL`, or `ASK_CLARIFICATION`), and dialogue passes all safety/crossover/token/JSON/injection checks:
  - Invokes `admissionValidator.validateAndAdmit(...)`.
  - **Admitted (>= 1 route)**: Uses the admitted routes (`1..3`, re-indexed display ordinals `1..N`), sets `aiDrivenRoutesAdmitted = true`, promotes `CLARIFY_ONLY` -> `PROPOSE_ONLY` (never `PERSIST_SELECTED`), merges `additionalUncertainties` & `guardNotes`, mirrors sanitized external `sourceUrl` onto `EvidenceRef` (`verified = false`), preserves all multi-round metadata (`externalDocuments`, `toolHistory`, `planningRoundsExecuted`, `externalRetrievalsExecuted`), and updates ephemeral `SessionProposalState` (creating `sessionProposalsOnly` if deterministic seeds were empty) so natural follow-ups (`"就做第一个吧。"` / `"选第一个"` / `"选第二个"` / `"还是先去那个遗迹"`) bind directly to the newly admitted AI routes.
  - **All Rejected (0 admitted)**: Falls back cleanly to `authoritative.proposedRoutes()` with guard note `all_ai_routes_rejected_fallback_deterministic` and `offlineFallbackUsed = true`, and additionally falls back `dialogue` to `groundedReplyZh` if the dialogue leaked rejected invented coordinates.
- **Read-Only & Authority Invariants Preserved**: `action.type` is unconditionally clamped to `NONE`, durable goal persistence remains exclusively under Java's `PlanPersistenceGuard` (never silently committed on advice turns), and non-planning turns pass through completely untouched.
