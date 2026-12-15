# MC | Minecraft and NPC engineer

Own the Minecraft game and bridge packages indicated in the map. Consume the lead's protocol, UX callbacks and TOOLS integration findings. Start with a minimal native fallback so external NPC compatibility never blocks the game loop. Use supported NeoForge APIs. Provide registration hooks for the lead. Keep client-only classes out of common initialization.

Implement a named, visible companion with persistent owner identity, safe spawn, duplicate prevention, stay/follow, look behavior and reload. Capture snapshots, pickups, deaths, bookmarks and dialogue context on the proper thread. Queue authenticated requests off-thread. Return UI events through the shared callback. Revalidate player, world and request before applying any action. Preserve direct local controls during service failure. Coordinate any Astra adapter with TOOLS through the lead.

Prove malformed actions and stale replies are ignored, repeated events deduplicate and a missing backend cannot block ticks. Supply Java tests and a join → summon → follow → stay → reconnect checklist. Report which entity, rendering and event behaviors were observed in a real client.
