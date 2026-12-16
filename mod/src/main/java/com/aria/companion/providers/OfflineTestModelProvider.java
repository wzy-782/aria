package com.aria.companion.providers;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.NativeModelProvider;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.ProtocolConstants;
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
        HeldItemSnapshot item = request.mainHandItem();
        String question = sanitizeText(request.playerMessage(), MAX_QUESTION_ECHO_LEN);

        String dialogue = item.empty()
                ? buildEmptyHandReply(question)
                : buildHeldItemReply(item, question);
        String bubble = buildOverheadBubble(item);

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
        evidence.fact = item.empty()
                ? "main_hand=empty"
                : "main_hand=" + sanitizeText(item.itemId(), MAX_DISPLAY_TEXT_LEN) + " x" + item.count();
        evidence.freshnessMs = Math.max(0L, nowMs - request.capturedAtMs());
        evidence.verified = true;
        response.evidence.add(evidence);

        return CompletableFuture.completedFuture(response);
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

    private static String buildOverheadBubble(HeldItemSnapshot item) {
        String raw;
        if (item.empty()) {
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
