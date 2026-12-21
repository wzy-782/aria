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
