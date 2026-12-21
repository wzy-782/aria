package com.aria.companion.runtime;

import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.providers.CloudReplyParser;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Opt-in local diagnostic. Only counters, enum values and fixed labels, never user/model text. */
final class QueryDiagnostics {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria.query");

    private QueryDiagnostics() {}

    static void record(NativeTurnRequest request, AriaProtocolModels.CompanionReplyResponse reply, int rounds) {
        if (Boolean.getBoolean("aria.queryDiagnostics")) LOGGER.info("{}", summary(request, reply, rounds));
    }

    static String summary(NativeTurnRequest request, AriaProtocolModels.CompanionReplyResponse reply, int rounds) {
        var plan = request.planningContext();
        var ctx = request.toolContext();
        var facts = request.knowledgeEvidence();
        boolean planning = plan != null && plan.planningActive();
        String subject = "none";
        if (facts != null && !facts.resolvedSubjectId().isBlank()) {
            for (var seen : facts.perceivedObjects()) {
                if (seen.registryId().equals(facts.resolvedSubjectId())) subject = seen.objectKind().name();
            }
        }
        int count = planning ? plan.externalDocuments().size() : ctx == null ? 0 : ctx.externalDocuments().size();
        boolean available = planning ? plan.externalRetrievalAvailable() : ctx != null && ctx.externalRetrievalAvailable();
        List<PlanningToolResult> history = planning ? plan.toolHistory() : ctx == null ? List.of() : ctx.toolHistory();
        String status = available || (!planning && ctx == null) ? "not_requested" : "off";
        if (ctx != null && ctx.guardNotes().contains("public_docs_unavailable")) status = "unavailable";
        if (ctx != null && ctx.guardNotes().contains("public_docs_budget_skipped")) status = "budget";
        for (var result : history) {
            if (!result.externalCall() && !PlanningToolRegistry.isExternalTool(result.toolName())) continue;
            status = switch (result.statusCode()) {
                case "NO_RESULTS" -> "no_match";
                case "EXTERNAL_PRIVACY_REFUSED", "EXTERNAL_DISABLED_BY_POLICY" -> "blocked";
                case "EXTERNAL_RETRIEVAL_ERROR", "EXTERNAL_SERVICE_UNAVAILABLE" -> "unavailable";
                case "EXTERNAL_RETRIEVAL_BUDGET_EXCEEDED" -> "budget";
                default -> result.externalCall() && !result.success() ? "failed" : status;
            };
        }
        if (count > 0) status = "found";
        return "planning=" + planning + " subject=" + subject + " nearby=" + request.nearbyEntitiesInView().size()
                + " guide=" + (ctx != null && ctx.hasGuideText()) + " external=" + status + " docs=" + count
                + " rounds=" + rounds + " malformed=" + (reply.missingFacts != null
                        && reply.missingFacts.contains(CloudReplyParser.FORMAT_FALLBACK));
    }
}
