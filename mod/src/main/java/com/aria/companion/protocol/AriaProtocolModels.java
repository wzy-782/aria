package com.aria.companion.protocol;

import com.google.gson.annotations.SerializedName;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Frozen v1.0.0 JSON DTOs shared between MC, UX, and the Python backend.
 */
public final class AriaProtocolModels {
    private AriaProtocolModels() {}

    public static final class Position3D {
        public double x;
        public double y;
        public double z;

        public Position3D() {}

        public Position3D(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    public static final class ItemStackSummary {
        @SerializedName("item_id")
        public String itemId = "";
        @SerializedName("display_name")
        public String displayName = "";
        public int count = 0;
        public int damage = 0;
        @SerializedName("max_damage")
        public int maxDamage = 0;
        public List<String> enchantments = new ArrayList<>();
        public Map<String, Object> components = new HashMap<>();
    }

    public static final class TargetSummary {
        public String kind = "none";
        public String id = "";
        @SerializedName("display_name")
        public String displayName = "";
        public Position3D position;
        public Map<String, Object> extra = new HashMap<>();
    }

    public static final class PlayerStateSummary {
        public double health = 20.0;
        @SerializedName("max_health")
        public double maxHealth = 20.0;
        @SerializedName("food_level")
        public int foodLevel = 20;
        public double saturation = 5.0;
        @SerializedName("xp_level")
        public int xpLevel = 0;
        @SerializedName("in_combat")
        public boolean inCombat = false;
        @SerializedName("in_screen")
        public boolean inScreen = false;
        @SerializedName("active_effects")
        public List<String> activeEffects = new ArrayList<>();
    }

    public static final class EquipmentSummary {
        @SerializedName("main_hand")
        public ItemStackSummary mainHand;
        @SerializedName("off_hand")
        public ItemStackSummary offHand;
        public ItemStackSummary head;
        public ItemStackSummary chest;
        public ItemStackSummary legs;
        public ItemStackSummary feet;
        public List<ItemStackSummary> accessories = new ArrayList<>();
    }

    public static final class NearbySummary {
        @SerializedName("hostiles_nearby")
        public boolean hostilesNearby = false;
        @SerializedName("nearby_entities")
        public List<String> nearbyEntities = new ArrayList<>();
        @SerializedName("nearby_blocks_of_interest")
        public List<String> nearbyBlocksOfInterest = new ArrayList<>();
        @SerializedName("companion_present")
        public boolean companionPresent = false;
        @SerializedName("companion_mode")
        public String companionMode = "absent";
        @SerializedName("companion_distance")
        public Double companionDistance;
    }

    public static final class ObservedContainer {
        @SerializedName("container_id")
        public String containerId = "";
        public String label = "";
        public String dimension = "minecraft:overworld";
        public Position3D position;
        public List<ItemStackSummary> items = new ArrayList<>();
        @SerializedName("observed_at_ms")
        public long observedAtMs;
        public String provenance = "observed_container";
    }

    public static final class ObservedTrade {
        @SerializedName("trade_id")
        public String tradeId = "";
        @SerializedName("villager_profession")
        public String villagerProfession = "";
        @SerializedName("location_label")
        public String locationLabel = "";
        public List<ItemStackSummary> inputs = new ArrayList<>();
        public ItemStackSummary output;
        public int uses = 0;
        @SerializedName("max_uses")
        public int maxUses = 12;
        @SerializedName("observed_at_ms")
        public long observedAtMs;
        public String provenance = "observed_trade";
    }

    public static final class RecipeIngredient {
        @SerializedName("item_id")
        public String itemId = "";
        public int count = 1;
        public String tag;
    }

    public static final class RecipeSnapshot {
        @SerializedName("recipe_id")
        public String recipeId = "";
        @SerializedName("recipe_type")
        public String recipeType = "minecraft:crafting_shaped";
        @SerializedName("output_item_id")
        public String outputItemId = "";
        @SerializedName("output_count")
        public int outputCount = 1;
        public List<RecipeIngredient> ingredients = new ArrayList<>();
        public String source = "mc_fallback";
        @SerializedName("overrides_vanilla")
        public boolean overridesVanilla = false;
    }

    public static final class WorldSnapshot {
        @SerializedName("schema_version")
        public String schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        @SerializedName("snapshot_id")
        public String snapshotId = "";
        @SerializedName("session_id")
        public String sessionId = "";
        @SerializedName("save_id")
        public String saveId = "";
        @SerializedName("player_uuid")
        public String playerUuid = "";
        @SerializedName("captured_at_ms")
        public long capturedAtMs;
        @SerializedName("game_tick")
        public long gameTick;
        public String dimension = "minecraft:overworld";
        public String biome = "unknown";
        @SerializedName("time_of_day")
        public long timeOfDay = 1000L;
        @SerializedName("is_day")
        public boolean isDay = true;
        public Position3D position = new Position3D(0.0, 64.0, 0.0);
        @SerializedName("player_state")
        public PlayerStateSummary playerState = new PlayerStateSummary();
        public EquipmentSummary equipment = new EquipmentSummary();
        public List<ItemStackSummary> inventory = new ArrayList<>();
        public TargetSummary target = new TargetSummary();
        @SerializedName("nearby_summary")
        public NearbySummary nearbySummary = new NearbySummary();
        @SerializedName("observed_containers")
        public List<ObservedContainer> observedContainers = new ArrayList<>();
        @SerializedName("observed_trades")
        public List<ObservedTrade> observedTrades = new ArrayList<>();
        @SerializedName("available_local_recipes")
        public List<RecipeSnapshot> availableLocalRecipes = new ArrayList<>();
        @SerializedName("recent_changes")
        public List<String> recentChanges = new ArrayList<>();
        @SerializedName("unknown_fields")
        public List<String> unknownFields = new ArrayList<>();
    }

    public static final class GameEvent {
        @SerializedName("schema_version")
        public String schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        @SerializedName("event_id")
        public String eventId = "";
        @SerializedName("dedup_key")
        public String dedupKey = "";
        @SerializedName("session_id")
        public String sessionId = "";
        @SerializedName("save_id")
        public String saveId = "";
        @SerializedName("player_uuid")
        public String playerUuid = "";
        @SerializedName("timestamp_ms")
        public long timestampMs;
        public String dimension = "minecraft:overworld";
        public Position3D position;
        @SerializedName("event_type")
        public String eventType = "";
        public String summary = "";
        public String provenance = "game_event";
        public Map<String, Object> payload = new HashMap<>();
        public String importance = "medium";
        public boolean untrusted = true;
    }

    public static final class EventBatchRequest {
        @SerializedName("schema_version")
        public String schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        @SerializedName("session_id")
        public String sessionId = "";
        @SerializedName("save_id")
        public String saveId = "";
        @SerializedName("player_uuid")
        public String playerUuid = "";
        public List<GameEvent> events = new ArrayList<>();
        public WorldSnapshot snapshot;
    }

    public static final class EventAckResponse {
        @SerializedName("schema_version")
        public String schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        @SerializedName("accepted_event_ids")
        public List<String> acceptedEventIds = new ArrayList<>();
        @SerializedName("deduplicated_event_ids")
        public List<String> deduplicatedEventIds = new ArrayList<>();
        @SerializedName("proactive_reply")
        public CompanionReplyResponse proactiveReply;
    }

    public static final class PlayerMessageRequest {
        @SerializedName("schema_version")
        public String schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        @SerializedName("request_id")
        public String requestId = "";
        @SerializedName("session_id")
        public String sessionId = "";
        @SerializedName("save_id")
        public String saveId = "";
        @SerializedName("player_uuid")
        public String playerUuid = "";
        @SerializedName("timestamp_ms")
        public long timestampMs;
        public String message = "";
        public WorldSnapshot snapshot;
        @SerializedName("direct_local_command")
        public String directLocalCommand;
        @SerializedName("silent_mode")
        public Boolean silentMode;
        @SerializedName("detail_requested")
        public boolean detailRequested = false;
    }

    public static final class AllowedAction {
        @SerializedName("action_id")
        public String actionId = "";
        public String type = "NONE";
        @SerializedName("requires_explicit_intent")
        public boolean requiresExplicitIntent = true;
        public String reason = "";
    }

    public static final class GoalChangeProposal {
        @SerializedName("goal_id")
        public String goalId = "";
        public String title = "";
        @SerializedName("target_status")
        public String targetStatus = "proposed";
        public String reason = "";
        public List<String> constraints = new ArrayList<>();
        @SerializedName("evidence_ids")
        public List<String> evidenceIds = new ArrayList<>();
    }

    public static final class EvidenceRef {
        @SerializedName("evidence_id")
        public String evidenceId = "";
        public String source = "snapshot";
        public String fact = "";
        @SerializedName("freshness_ms")
        public Long freshnessMs;
        public boolean verified = true;
        @SerializedName("source_url")
        public String sourceUrl;
    }

    public static final class UsageStats {
        @SerializedName("prompt_tokens")
        public Integer promptTokens;
        @SerializedName("completion_tokens")
        public Integer completionTokens;
        @SerializedName("total_tokens")
        public Integer totalTokens;
        @SerializedName("cached_input_tokens")
        public Integer cachedInputTokens;
        @SerializedName("reasoning_tokens")
        public Integer reasoningTokens;
        @SerializedName("tool_calls")
        public int toolCalls = 0;
        @SerializedName("inference_requests")
        public int inferenceRequests = 0;
        @SerializedName("retry_count")
        public int retryCount = 0;
        @SerializedName("estimated_cost_usd")
        public Double estimatedCostUsd;
        @SerializedName("provider_reported")
        public boolean providerReported = false;
    }

    public static final class CompanionReplyResponse {
        @SerializedName("schema_version")
        public String schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        @SerializedName("request_id")
        public String requestId = "";
        @SerializedName("session_id")
        public String sessionId = "";
        @SerializedName("save_id")
        public String saveId = "";
        @SerializedName("player_uuid")
        public String playerUuid = "";
        @SerializedName("timestamp_ms")
        public long timestampMs;
        public String status = "ok";
        public String speaker = "Aria";
        public String dialogue = "";
        @SerializedName("overhead_bubble")
        public String overheadBubble;
        @SerializedName("narration")
        public String narration;
        /** True when a suppressed narration triggered prompt-injection detection (never read from wire JSON). */
        public transient boolean narrationInjectionDetected;
        @SerializedName("mood")
        public String mood;
        /** True only when the provider explicitly returned a recognized {@link CompanionMood}. */
        public transient boolean moodExplicit;
        @SerializedName("gesture")
        public String gesture;
        /** Verified observation ID acknowledged by this reply (never read from wire JSON). */
        public transient String addressedObservationId;
        public AllowedAction action = new AllowedAction();
        public transient boolean actionAppliedVerified;
        /** True when the parser ignored a disallowed structured action or command (never read from wire JSON). */
        public transient boolean rejectedStructuredAction;
        @SerializedName("proposed_goal_changes")
        public List<GoalChangeProposal> proposedGoalChanges = new ArrayList<>();
        public List<EvidenceRef> evidence = new ArrayList<>();
        @SerializedName("missing_facts")
        public List<String> missingFacts = new ArrayList<>();
        @SerializedName("reconsider_when")
        public List<String> reconsiderWhen = new ArrayList<>();
        public String mode = "fake";
        public UsageStats usage;
        @SerializedName("error_code")
        public String errorCode;
        @SerializedName("error_message")
        public String errorMessage;
        public transient PlanningTurnBundle planningResult;
        public transient List<PlanningToolRequest> requestedPlanningTools;
        public transient List<AiRouteProposal> proposedAiRoutes;
        /** Optional validated, untrusted memory-update proposals (never read from wire JSON). */
        public transient List<MemoryUpdateProposal> memoryUpdates;
        /** Provider finish_reason for this round, e.g. stop/tool_calls/length (never read from wire JSON). */
        public transient String finishReason;
        /** Secret-redacted, bounded raw assistant content for opt-in turn tracing (never read from wire JSON). */
        public transient String rawModelContent;
        /** True when {@link #requestedPlanningTools} originated from native {@code message.tool_calls}. */
        public transient boolean nativeToolCalls;
    }

    public static final class ActionResultReport {
        @SerializedName("schema_version")
        public String schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        @SerializedName("action_id")
        public String actionId = "";
        @SerializedName("request_id")
        public String requestId = "";
        @SerializedName("session_id")
        public String sessionId = "";
        @SerializedName("save_id")
        public String saveId = "";
        @SerializedName("player_uuid")
        public String playerUuid = "";
        @SerializedName("timestamp_ms")
        public long timestampMs;
        @SerializedName("action_type")
        public String actionType = "NONE";
        public String outcome = "applied";
        public String detail = "";
    }

    public static final class CancellationRequest {
        @SerializedName("schema_version")
        public String schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        @SerializedName("request_id")
        public String requestId = "";
        @SerializedName("session_id")
        public String sessionId = "";
        @SerializedName("save_id")
        public String saveId = "";
        @SerializedName("player_uuid")
        public String playerUuid = "";
        @SerializedName("timestamp_ms")
        public long timestampMs;
        public String reason = "player_cancelled";
    }

    public static final class CancellationResponse {
        @SerializedName("schema_version")
        public String schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        @SerializedName("request_id")
        public String requestId = "";
        public boolean cancelled = false;
    }
}
