package com.aria.companion.providers;

import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.MaterialShortfallEntry;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Explicit in-memory offline test model provider for J1 held-item Q&A.
 * Never performs network I/O, never contacts the legacy Python service, and never reads API keys.
 * Replies are always visibly tagged with {@code [离线测试模式]} and grounded strictly in the
 * immutable {@link HeldItemSnapshot} captured on the Minecraft server thread.
 */
public final class OfflineTestModelProvider implements NativeModelProvider {
    public static final String PROVIDER_ID = "offline_test_provider";
    public static final String MODE_TAG = "java_offline_test";
    public static final String OFFLINE_TEST_BANNER = "[离线测试模式]";

    private static final int MAX_DISPLAY_TEXT_LEN = 120;
    private static final int MAX_QUESTION_ECHO_LEN = 80;
    private static final int MAX_ENCHANTMENTS_SHOWN = 6;
    private static final int MAX_BUBBLE_LEN = 64;

    public OfflineTestModelProvider() {}

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public String modeTag() {
        return MODE_TAG;
    }

    @Override
    public boolean isTestProvider() {
        return true;
    }

    @Override
    public CompletableFuture<AmbientReactionResult> generateAmbientReaction(
            AmbientReactionRequest request, CancellationToken cancellationToken) {
        return CompletableFuture.completedFuture(
                AmbientReactionResult.skipped(AmbientReactionResult.STATUS_SKIPPED_OFFLINE));
    }

    @Override
    public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
            NativeTurnRequest request, CancellationToken cancellationToken) {
        Objects.requireNonNull(request, "request");
        CancellationToken token = cancellationToken == null ? CancellationToken.NONE : cancellationToken;
        if (token.isCancelled()) {
            CompletableFuture<AriaProtocolModels.CompanionReplyResponse> cancelled = new CompletableFuture<>();
            cancelled.cancel(false);
            return cancelled;
        }

        long nowMs = System.currentTimeMillis();
        PlanningTurnBundle planning = request.planningContext();
        if (planning != null && planning.planningActive()) {
            return CompletableFuture.completedFuture(buildPlanningResponse(request, planning, nowMs));
        }

        HeldItemSnapshot item = request.mainHandItem();
        MainHandState handState = request.mainHandState();
        String question = sanitizeText(request.playerMessage(), MAX_QUESTION_ECHO_LEN);

        String dialogue;
        if (handState == MainHandState.UNKNOWN) {
            dialogue = buildUnknownHandReply(question, request.unknownFields());
        } else if (handState == MainHandState.EMPTY || item.empty()) {
            dialogue = buildEmptyHandReply(question);
        } else {
            dialogue = buildHeldItemReply(item, question);
        }
        KnowledgeEvidenceBundle knowledge = request.knowledgeEvidence();
        if (knowledge != null) {
            dialogue = appendKnowledgeSummary(dialogue, knowledge);
        }
        String bubble = buildOverheadBubble(handState, item);

        AriaProtocolModels.CompanionReplyResponse response = new AriaProtocolModels.CompanionReplyResponse();
        response.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        response.requestId = request.requestId();
        response.sessionId = request.session().sessionId();
        response.saveId = request.session().saveId();
        response.playerUuid = request.session().playerUuid();
        response.timestampMs = nowMs;
        response.status = "ok";
        response.speaker = "Aria";
        response.dialogue = dialogue;
        response.overheadBubble = bubble;
        response.mode = MODE_TAG;

        AriaProtocolModels.AllowedAction action = new AriaProtocolModels.AllowedAction();
        action.actionId = "";
        action.type = AllowedActionType.NONE.name();
        action.requiresExplicitIntent = true;
        action.reason = "offline_test_read_only";
        response.action = action;

        AriaProtocolModels.UsageStats usage = new AriaProtocolModels.UsageStats();
        usage.providerReported = false;
        usage.toolCalls = 0;
        usage.inferenceRequests = 0;
        usage.retryCount = 0;
        response.usage = usage;

        AriaProtocolModels.EvidenceRef evidence = new AriaProtocolModels.EvidenceRef();
        evidence.evidenceId = "ev-main-hand-" + request.requestId();
        evidence.source = "main_hand_snapshot";
        if (handState == MainHandState.UNKNOWN) {
            String reason = request.unknownFields().isEmpty()
                    ? "capture_unavailable"
                    : sanitizeText(String.join(",", request.unknownFields()), 96);
            evidence.fact = "main_hand=unknown (" + reason + ")";
            evidence.verified = false;
        } else if (handState == MainHandState.EMPTY || item.empty()) {
            evidence.fact = "main_hand=empty";
            evidence.verified = true;
        } else {
            evidence.fact = "main_hand=" + sanitizeText(item.itemId(), MAX_DISPLAY_TEXT_LEN) + " x" + item.count();
            evidence.verified = true;
        }
        evidence.freshnessMs = Math.max(0L, nowMs - request.capturedAtMs());
        response.evidence.add(evidence);

        if (knowledge != null) {
            DataFreshness df = knowledge.dataFreshness();
            AriaProtocolModels.EvidenceRef kRef = new AriaProtocolModels.EvidenceRef();
            kRef.evidenceId = "ev-knowledge-" + request.requestId();
            kRef.source = df.source().isEmpty() ? "local_modpack_knowledge" : sanitizeText(df.source(), 64);
            kRef.verified = df.status() == EvidenceStatus.VERIFIED_CURRENT;
            kRef.freshnessMs = df.freshnessMs();
            kRef.fact = "query=" + sanitizeText(knowledge.queryKind(), 40)
                    + ", status=" + df.status().name()
                    + ", recipes=" + knowledge.recipes().size()
                    + ", counts=" + knowledge.relevantItemCounts().size();
            response.evidence.add(kRef);
        }

        return CompletableFuture.completedFuture(response);
    }

    private static AriaProtocolModels.CompanionReplyResponse buildPlanningResponse(
            NativeTurnRequest request, PlanningTurnBundle planning, long nowMs) {
        PlanningCompanionId companion = PlanningCompanionId.fromId(planning.companionId());

        AriaProtocolModels.CompanionReplyResponse response = new AriaProtocolModels.CompanionReplyResponse();
        response.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        response.requestId = request.requestId();
        response.sessionId = request.session().sessionId();
        response.saveId = request.session().saveId();
        response.playerUuid = request.session().playerUuid();
        response.timestampMs = nowMs;
        response.status = "ok";
        response.speaker = companion.displayName();
        response.dialogue = buildPlanningDialogue(planning);
        response.overheadBubble = buildPlanningBubble(planning);
        response.mode = MODE_TAG;

        AriaProtocolModels.AllowedAction action = new AriaProtocolModels.AllowedAction();
        action.actionId = "";
        action.type = AllowedActionType.NONE.name();
        action.requiresExplicitIntent = true;
        action.reason = "offline_test_read_only";
        response.action = action;

        AriaProtocolModels.UsageStats usage = new AriaProtocolModels.UsageStats();
        usage.providerReported = false;
        usage.toolCalls = 0;
        usage.inferenceRequests = 0;
        usage.retryCount = 0;
        response.usage = usage;

        response.planningResult = planning;
        return response;
    }

    private static String buildPlanningDialogue(PlanningTurnBundle planning) {
        StringBuilder sb = new StringBuilder(256);
        sb.append(OFFLINE_TEST_BANNER).append(' ');
        String grounded = sanitizePreservingNewlines(planning.groundedReplyZh(), 2_000);
        if (!grounded.isEmpty()) {
            sb.append(grounded);
        } else {
            sb.append("已基于当前本地证据整理冒险规划建议。");
        }
        sb.append("\n（规划摘要：候选路线 ")
                .append(planning.proposedRoutes().size())
                .append(" 条，目标动作：")
                .append(goalActionLabelZh(planning.goalAction()))
                .append("）");
        String step = sanitizeText(planning.immediateVerifiableStep(), 160);
        if (!step.isEmpty() && !grounded.contains(step)) {
            sb.append("\n可立即验证的下一步：").append(step);
        }
        return sb.toString();
    }

    private static String buildPlanningBubble(PlanningTurnBundle planning) {
        String groundedBubble = sanitizeText(planning.groundedBubbleZh(), 48);
        String raw = groundedBubble.isEmpty()
                ? OFFLINE_TEST_BANNER + " 候选路线 " + planning.proposedRoutes().size() + " 条"
                : OFFLINE_TEST_BANNER + " " + groundedBubble;
        return truncate(raw, MAX_BUBBLE_LEN);
    }

    private static String goalActionLabelZh(PlanningGoalAction action) {
        if (action == null) {
            return "无变更";
        }
        return switch (action) {
            case PROPOSE_ONLY -> "仅提出建议";
            case PERSIST_SELECTED -> "已记录玩家确认目标";
            case PAUSE -> "已暂停目标";
            case REJECT -> "已记录拒绝并调整建议";
            case CLARIFY_ONLY -> "需先澄清确认";
            case NONE -> "无目标变更";
        };
    }

    private static String sanitizePreservingNewlines(String raw, int maxLen) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), maxLen));
        boolean prevNewline = false;
        int len = raw.length();
        for (int i = 0; i < len && out.length() < maxLen; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (ch == '\r') {
                if (i + 1 < len && raw.charAt(i + 1) == '\n') {
                    i++;
                }
                if (!prevNewline && !out.isEmpty()) {
                    out.append('\n');
                    prevNewline = true;
                }
                continue;
            }
            if (ch == '\n') {
                if (!prevNewline && !out.isEmpty()) {
                    out.append('\n');
                    prevNewline = true;
                }
                continue;
            }
            if (ch < 0x20 || ch == 0x7F) {
                continue;
            }
            out.append(ch);
            prevNewline = false;
        }
        return out.toString().trim();
    }

    private static String appendKnowledgeSummary(String baseDialogue, KnowledgeEvidenceBundle bundle) {
        StringBuilder sb = new StringBuilder(baseDialogue.length() + 256);
        sb.append(baseDialogue);
        sb.append("\n[J3 本地知识摘要] 状态=").append(bundle.dataFreshness().status().name())
                .append("，配方数=").append(bundle.recipes().size())
                .append("，用途数=").append(bundle.usages().size());
        if (!bundle.relevantItemCounts().isEmpty()) {
            AggregatedItemCount first = bundle.relevantItemCounts().get(0);
            sb.append("；物品统计(").append(sanitizeText(first.itemId(), 64)).append("): 携带=")
                    .append(first.verifiedCarriedCount() == null ? "未知" : first.verifiedCarriedCount())
                    .append(", 可达存储=")
                    .append(first.verifiedAccessibleStorageCount() == null ? "未知" : first.verifiedAccessibleStorageCount())
                    .append(", 历史箱子=")
                    .append(first.historicalObservedStorageCount() == null ? "未知" : first.historicalObservedStorageCount());
        }
        if (!bundle.shortfalls().isEmpty()) {
            MaterialShortfallEntry sf = bundle.shortfalls().get(0);
            sb.append("；材料缺口(").append(sanitizeText(sf.requiredItemOrTag(), 64)).append("): 缺 ")
                    .append(sf.missingFromCarried() == null ? "未知" : sf.missingFromCarried());
        }
        if (!bundle.recipes().isEmpty()) {
            RecipeRecord firstRecipe = bundle.recipes().get(0);
            RecipeProcessMetadata meta = firstRecipe.processMetadata();
            if (meta != null && !meta.heatRequirement().isEmpty()) {
                sb.append("；热源需求=").append(sanitizeText(meta.heatRequirement(), 32));
            }
            if (meta != null && meta.isMultiStage()) {
                sb.append("；多阶段=")
                        .append(meta.stageCount())
                        .append("x")
                        .append(meta.loops());
            }
        }
        if (!bundle.unsupportedMechanicsNotes().isEmpty()) {
            sb.append("；不支持机制：").append(sanitizeText(bundle.unsupportedMechanicsNotes().get(0), 80));
        }
        if (!bundle.unknownReasons().isEmpty()) {
            sb.append("；未知原因：").append(sanitizeText(bundle.unknownReasons().get(0), 80));
        }
        return sb.toString();
    }

    private static String buildHeldItemReply(HeldItemSnapshot item, String question) {
        String itemId = sanitizeText(item.itemId(), MAX_DISPLAY_TEXT_LEN);
        String displayName = sanitizeText(item.displayName(), MAX_DISPLAY_TEXT_LEN);

        StringBuilder sb = new StringBuilder(220);
        sb.append(OFFLINE_TEST_BANNER).append(" 已识别主手物品：");
        if (!displayName.isEmpty() && !displayName.equals(itemId)) {
            sb.append(displayName).append("（").append(itemId).append("）");
        } else {
            sb.append(itemId);
        }
        sb.append("，数量：").append(item.count());

        if (item.maxDamage() > 0) {
            int remaining = Math.max(0, item.maxDamage() - item.damage());
            sb.append("，耐久：").append(remaining).append('/').append(item.maxDamage());
        }

        List<String> enchantments = item.enchantments();
        if (enchantments != null && !enchantments.isEmpty()) {
            sb.append("，附魔：");
            int shown = Math.min(enchantments.size(), MAX_ENCHANTMENTS_SHOWN);
            for (int i = 0; i < shown; i++) {
                if (i > 0) {
                    sb.append('、');
                }
                sb.append(sanitizeText(enchantments.get(i), 64));
            }
            if (enchantments.size() > shown) {
                sb.append(" 等 ").append(enchantments.size()).append(" 项");
            }
        }
        sb.append("。\n");

        if (!question.isEmpty()) {
            sb.append("关于你的提问「").append(question).append("」：");
        }
        sb.append("当前为纯 Java 离线测试占位回复，并非真实大模型推理；接入正式云端模型后将结合当前整合包配方与上下文为你解答用途。");
        return sb.toString();
    }

    private static String buildEmptyHandReply(String question) {
        StringBuilder sb = new StringBuilder(160);
        sb.append(OFFLINE_TEST_BANNER)
                .append(" 你当前处于空手状态（主手没有持有物品）。请将想询问的物品拿到主手后再提问。");
        if (!question.isEmpty()) {
            sb.append("\n关于你的提问「").append(question).append("」：");
        } else {
            sb.append('\n');
        }
        sb.append("当前为纯 Java 离线测试占位回复，并非真实大模型推理。");
        return sb.toString();
    }

    private static String buildUnknownHandReply(String question, List<String> unknownFields) {
        StringBuilder sb = new StringBuilder(180);
        sb.append(OFFLINE_TEST_BANNER)
                .append(" 当前无法读取主手物品状态（采集结果未知，不能确认是否为空手）");
        if (unknownFields != null && !unknownFields.isEmpty()) {
            sb.append("（原因：").append(sanitizeText(String.join(", ", unknownFields), 80)).append("）");
        }
        sb.append("。");
        if (!question.isEmpty()) {
            sb.append("\n关于你的提问「").append(question).append("」：");
        } else {
            sb.append('\n');
        }
        sb.append("当前为纯 Java 离线测试占位回复，请确认处于有效存档后重试。");
        return sb.toString();
    }

    private static String buildOverheadBubble(MainHandState handState, HeldItemSnapshot item) {
        String raw;
        if (handState == MainHandState.UNKNOWN) {
            raw = OFFLINE_TEST_BANNER + " 主手状态未知，请稍后重试";
        } else if (handState == MainHandState.EMPTY || item.empty()) {
            raw = OFFLINE_TEST_BANNER + " 当前空手，请手持物品再问";
        } else {
            String displayName = sanitizeText(item.displayName(), 40);
            String label = !displayName.isEmpty() ? displayName : sanitizeText(item.itemId(), 40);
            raw = OFFLINE_TEST_BANNER + " 主手：" + label + " x" + item.count();
        }
        return truncate(raw, MAX_BUBBLE_LEN);
    }

    private static String sanitizeText(String raw, int maxLen) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), maxLen));
        boolean prevSpace = false;
        int len = raw.length();
        for (int i = 0; i < len && out.length() < maxLen; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (ch < 0x20 || ch == 0x7F || Character.isWhitespace(ch)) {
                if (!prevSpace && !out.isEmpty()) {
                    out.append(' ');
                    prevSpace = true;
                }
                continue;
            }
            out.append(ch);
            prevSpace = false;
        }
        return out.toString().trim();
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text == null ? "" : text;
        }
        return text.substring(0, Math.max(0, maxLen - 1)) + "…";
    }
}
