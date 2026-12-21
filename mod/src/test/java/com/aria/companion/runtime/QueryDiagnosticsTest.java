package com.aria.companion.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.planning.tools.PlanningToolRegistry;
import com.aria.companion.protocol.*;
import com.aria.companion.providers.CloudReplyParser;
import java.util.List;
import org.junit.jupiter.api.Test;

class QueryDiagnosticsTest {
    private String trace(String tool, String status, List<String> guards) {
        var result = new PlanningToolResult("secret-call", tool, true, false, status,
                "secret-summary", List.of(), List.of(), guards);
        var ctx = TurnToolContext.initial(true, true)
                .withRoundResults(List.of(), List.of(), List.of(result), 1, 0, List.of());
        var request = NativeTurnRequest.fromCapture("secret-request", new SessionContext("secret-session", "secret-save",
                "secret-player"), "secret-message", false, MainHandCaptureResult.empty("minecraft:overworld", 1000L))
                .withToolContext(ctx);
        var reply = new AriaProtocolModels.CompanionReplyResponse();
        reply.dialogue = "secret-answer";
        reply.missingFacts = List.of(CloudReplyParser.FORMAT_FALLBACK);
        return QueryDiagnostics.summary(request, reply, 2);
    }

    @Test void logOnlyFixedValuesAndDistinguishLocalAndExternalMisses() {
        String local = trace("local", "NO_RESULTS", List.of());
        assertEquals("planning=false subject=none nearby=0 guide=false external=not_requested docs=0 rounds=2 malformed=true", local);
        assertTrue(trace(PlanningToolRegistry.TOOL_LOOKUP_MOD_DOCUMENTATION, "NO_RESULTS", List.of("external_cache_hit"))
                .contains("external=no_match"));
        assertFalse(trace("secret-tool", "secret-code", List.of("secret-note")).contains("secret"));
    }
}
