# Delivery and review gates

Deliver both readable Chinese design bibles and machine-readable UTF-8 JSON content with JSON Schemas, realistic fixtures, validation commands, failing examples isolated from production content, and an implementation backlog. Mark P0 first playable, P1 full stories and P2 extended variants. This is a design deliverable. Do not claim to have produced playable gameplay, final 3D assets, audio recordings or a working loader. Map proposed fields to the current repository and identify new implementation work.

## Minimum production inventory

- One coherent world bible, three character bibles and editable per-character prompt drafts. One complete prologue, three distinct paths plus mixed and skip routes. Six to ten world chapters, six to ten personal chapters per companion, fifteen to twenty authored side quests per companion and at least fifty distinct dynamic templates. Distinguish chapter, scene, branch and template.
- At least 100 distinct player interactions, 100 environmental or camp reactions, 50 memory callbacks and 60–100 animation briefs. At least 150 authored lines per companion with contexts, plus representative multi-turn scenes. One relationship model, party protocol, rescue specification and audio cue sheet. Include several unprompted moments where the correct response is silence.
- Deliver in quality-controlled batches. Each content record has one primary owner and category. Do not count translations, parameter swaps, cosmetic variants or repeated barks as new designs. Report actual unique counts and remaining gaps. Run sample reviews across the whole collection.

## Required structure

Every record needs a stable ID, version, localization key where applicable, owner, priority, dependencies, state predicates, outcome or purpose, source of truth and fallback. Tailor schemas to record types. Represent conditions and effects through bounded declarative operations. Prohibit arbitrary code, shell commands and direct model writes to game state.

Quest nodes need entry, scene direction, player verb, choices with distinct consequences, player-visible objective, rejection, postponement, failure/recovery, pre-completion, next IDs, checkpoints and idempotent rewards. Specify location substitutes, dead or unavailable cast replacements and offline lines. Include fully written key scenes and endings. Do not stop at chapter summaries.

Dialogue and event records need speaker, audience, witness scope, knowledge gate, emotional state, exact Chinese line or silence, intent, response window, animation and sound references, cooldown and interruption policy. Memory records distinguish factual provenance from interpretation. Animation records need rig assumptions, affected bones, prop, duration, timing beats, blend/loop, root movement, allowed states, interrupt priority, cancellation cleanup and low-cost fallback. Document which existing slim-player actions can be reused and which need custom geometry.

## Executable acceptance

Provide one offline command, its dependencies and recorded output. Validate schema, duplicate IDs, broken references, illegal transitions, unreachable endings, missing fallback paths, rewards on repeated events and cyclic softlocks. Use fixture-based state traversal with explicit coverage limits. Demonstrate at least one deliberately broken fixture caught by each important validator. Separate automated checks from subjective review. Report uncovered states honestly.

Exercise all of these cases:

1. Three pure routes, a mixed path, a tie, skip, old save, destroyed station, world without third-party mods, player already has the objective and reload after reward.
2. All eight surviving-party subsets, including solo player, with relevant story gates. Swap during a quest. A private confession stays private during later group banter. Dead characters cannot send fresh lines.
3. Friendship-only completion for every lead, mutual romance, refusal, breakup, reconciliation by mutual choice and disabling romance midway. No repeated pressure or mechanically inferior friendship.
4. Casual, Adventure and Hardcore. Test injury, interrupted rescue, legitimate loss, last survivor, pause, portal, unload, reload, pathing fault and duplicate death events. Check memorial, equipment and replacement quest paths.
5. Same pack, two different saves. A surprising relic changes a recommendation only when there is evidence. The player refuses travel. Aria revises her plan without inventing the past. Verify an uncertain item and an unavailable recipe. Show how background knowledge stays separate from observed events.
6. Three companions, muted chat, combat interruption, offline backend, slow model and late reply. No per-tick inference. Include a call budget table covering ordinary questions, shared banter, private scenes and explicit tool follow-ups. State assumptions. Do not claim measured performance.

## Final package

INDEX.md links every output. Include a readable walkthrough with alternate choices, one complete data-to-animation trace and a two-hour ordinary play outline with long quiet stretches. Include JSON/CSV counts, validator output, review findings before and after corrections, outstanding risks and a prioritized handoff for engineering, art and audio. Report in Chinese what was authored, what was automatically validated and what still requires in-game testing.
