# Team B — Remaining Limitations & Honest Scope Boundaries

1. **Client GUI / Keybind / Localized Resource Pack Verification (Unverified in Headless Suite)**:
   - Headless JUnit tests and headless NeoForge `GameTestServer` do **not** render the physical Minecraft client screen, client crosshair block-outline overlay, JEI/EMI GUI screens, or dynamic client-side `ResourcePack` localization overrides.
   - Server-thread capture uses canonical registry names (`item.getDescription().getString()` / `entity.getType().getDescription().getString()`) backed by server/default English (`en_us`) fallback keys so player-applied anvil/name-tag custom names never leak into Team F external lookups; localized client-language presentation requires client resolution.

2. **Server-Safe Tooltip Extraction (`Dist.DEDICATED_SERVER` Guard)**:
   - On a dedicated server distribution, third-party `Item.appendHoverText(...)` implementations sometimes reference `Minecraft.getInstance()` or client key-mapping classes (`RuntimeDistCleaner`).
   - `GenericObjectPerceptionCapture` intentionally skips calling third-party `appendHoverText` when `FMLEnvironment.dist.isDedicatedServer()` (capturing only vanilla tooltips + bounded public `DataComponents` summaries such as rarity, enchantments, potion contents, trim, unbreakable, food/dyed metadata, and sanitized `LORE`). Rich client-only tooltip lines remain unavailable on dedicated servers without client sync.

3. **Block / Entity Runtime Internal State (Without Per-Mod Adapters)**:
   - Generic block perception captures observable `BlockState` properties, `BlockEntityType` registry ID, and public capabilities/interfaces (`MenuProvider`, `Container`, `Capabilities.ItemHandler.BLOCK`, `Nameable`), while unopened `RandomizableContainer` loot chests are strictly redacted (`unopened_loot_container_restricted`).
   - Custom internal inventories, energy buffers, tank levels, ritual timers, multiblock validity, or proprietary entity AI goals of arbitrary unseen mods remain explicitly `UNKNOWN` unless surfaced in `BlockState` properties or observed container menus.

4. **Structure Recognition & Exploration Completion Boundaries**:
   - `ExplorationObservationRecorder` inspects loaded `ServerLevel.structureManager()` starts **only when `pos` and every referenced start chunk are already loaded in memory** (`isInWorldBounds`, `isLoaded`, `getChunkNow != null`) and **strictly requires `structureHasPieceAt(pos, start)`** containment (never recording nearby, overhead, or coarse union bounding-box overlaps). It never triggers chunk loading or uses `/locate` (`findNearestMapStructure`).
   - Generic Minecraft structure APIs cannot determine whether a player explored, looted, or cleared a structure; therefore entered structure pieces remain `VISITED` with `"completion_unknown"`, distinguishing visited from `COMPLETED_UNKNOWN`.
   - Landmarks without registered Minecraft `Structure` types require explicit calls to `ExplorationObservationRecorder.recordLandmark(...)`.

5. **Cloud Wire Serialization (Wave 3 Update)**:
   - Implemented in `KnowledgeEvidenceSerializer.java` (`18,432` UTF-8 B cap across full, compact, and minimal modes with progressive shrink fallback). Outbound HTTP payloads now carry structured `perceived_objects` (tags, tooltips marked `tooltips_untrusted: true`, `block_state_properties`, `health`/`max_health`, `behavior_or_aggression_state`, `candidate_mod_ids`, `unknown_fields`), public `exploration_observations` (deterministic `recency_category`, `biome_id`, `observation_count`, `"completion_unknown"` note, zero coords/timestamps), and `external_lookup_descriptors` (full mode only, never leaking `declared_urls`).
   - Still bounded by upstream capture depth: third-party `Item.appendHoverText` lines remain disabled on `Dist.DEDICATED_SERVER`, `possession_status` in live `PerceivedObjectSnapshot` remains `UNKNOWN` unless enriched by `tools/**` (`DefaultTurnEvidenceProvider` lines `1532`, `1599`), and `OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES` (`65,536` B) remains enforced.

6. **Unseen Mods vs Synthetic Fixtures**:
   - Real unadapted mod testing in NeoForge `GameTestServer` covered loaded mods in the 22-mod environment (`artifacts`, `apotheosis`, `patchouli`, `curios`, `farmersdelight`, `create`, `mekanism`). Arbitrary external modpacks not present in `mod/.gametest_mods/` are not claimed to be exhaustively verified.
   - Missing mod metadata (`metadataPresent = false`), multi-mod namespace collisions (`"shared_pack:*"`), `forge` shared-namespace hints, and synthetic magic/fauna mods (`arcane_wilds`, `eldritch_fauna`, `twilight_shard`, `ore_core`) are tested via clearly labeled synthetic L1/L2 fixtures.

7. **Minecraft Version & Team Boundaries**:
   - External web retrieval / Wiki / MCMod.cn scraping / LLM tool calling remain unimplemented by design (owned by Team F).
   - Dynamic multi-step adventure planning remains unimplemented by design (owned by Team A).
   - Minecraft stays strictly on `1.21.1` / NeoForge `21.1.268` pure Java runtime.
