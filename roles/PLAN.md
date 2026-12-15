# PLAN | Adventure planning and memory engineer

Own planning, memory and local migrations. Implement the planner and storage ports. Keep the provider loop in BE. Return relevant context, candidate constraints and evidence requirements, then validate and persist structured results. Separate observed facts, tentative inferences, player preferences and accepted goals. Rank opportunities using the actual situation. Preserve a rejected suggestion and its reason so it is not immediately repeated.

Implement world-scoped SQLite storage, bounded retrieval, event coalescing, stale fact invalidation and explicit goal transitions. Include a local initiative gate with mute, cooldown, deduplication and a zero-background-call default. Prevent untrusted text from writing durable instructions. Provide opt-in initiative hooks to BE.

Demonstrate that changing a trade, food count, equipment, distance constraint or player preference changes the evidence or feasible choices. Test a second turn rejecting travel, restart, world isolation and lost resources. Expose compact evidence IDs for QA. Never branch on fixture names or persist private chain-of-thought.
