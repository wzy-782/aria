package com.aria.companion.bridge;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ProtocolConstants;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AriaHttpClientTest {
    private static final String TEST_TOKEN = "aria-local-secret-xyz987";

    private HttpServer server;
    private ExecutorService serverExecutor;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (serverExecutor != null) {
            serverExecutor.shutdownNow();
            serverExecutor = null;
        }
    }

    private int startStubServer(java.util.function.Consumer<HttpServer> configurator) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "aria-test-http");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(serverExecutor);
        configurator.accept(server);
        server.start();
        return server.getAddress().getPort();
    }

    @Test
    void performsAuthenticatedLoopbackRoundTripAndParsesChineseReply() throws Exception {
        AtomicReference<String> receivedToken = new AtomicReference<>();
        AtomicReference<String> receivedBody = new AtomicReference<>();

        int port = startStubServer(http -> {
            http.createContext("/v1/health", exchange -> {
                byte[] resp = """
                        {"status":"ok","schema_version":"1.0.0","mode":"fake","provider_name":"fake-local","mcp_status":"fallback"}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
            http.createContext("/v1/turns", exchange -> {
                receivedToken.set(exchange.getRequestHeaders().getFirst(ProtocolConstants.AUTH_HEADER));
                receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] resp = """
                        {
                          "schema_version":"1.0.0",
                          "request_id":"req-loop-001",
                          "session_id":"sess-1",
                          "save_id":"save-1",
                          "player_uuid":"11111111-2222-3333-4444-555555555555",
                          "timestamp_ms":1765793501200,
                          "status":"ok",
                          "speaker":"Aria",
                          "dialogue":"先去补面盾牌，再决定往哪边探路？",
                          "overhead_bubble":"先补面盾牌？",
                          "action":{"action_id":"act-1","type":"NONE","requires_explicit_intent":true,"reason":"advice"},
                          "mode":"fake"
                        }
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
        });

        AriaConfig config = new AriaConfig("127.0.0.1", port, Path.of("unused.token"), 5_000);
        AriaHttpClient client = new AriaHttpClient(config, () -> TEST_TOKEN, System::currentTimeMillis);

        AriaHttpClient.HealthResponse health = client.fetchHealth();
        assertEquals("ok", health.status);
        assertEquals("fake", health.mode);
        assertEquals("fake-local", health.providerName);

        AriaProtocolModels.PlayerMessageRequest req = new AriaProtocolModels.PlayerMessageRequest();
        req.requestId = "req-loop-001";
        req.sessionId = "sess-1";
        req.saveId = "save-1";
        req.playerUuid = "11111111-2222-3333-4444-555555555555";
        req.timestampMs = System.currentTimeMillis();
        req.message = "我们接下来干嘛？";
        req.snapshot = new AriaProtocolModels.WorldSnapshot();
        req.snapshot.snapshotId = "snap-1";
        req.snapshot.sessionId = req.sessionId;
        req.snapshot.saveId = req.saveId;
        req.snapshot.playerUuid = req.playerUuid;

        AriaProtocolModels.CompanionReplyResponse reply = client.postTurnAsync(req).join();
        assertEquals(TEST_TOKEN, receivedToken.get());
        assertTrue(receivedBody.get().contains("我们接下来干嘛？"));
        assertEquals("先去补面盾牌，再决定往哪边探路？", reply.dialogue);
        assertEquals("先补面盾牌？", reply.overheadBubble);
    }

    @Test
    void rejectsOversizedRequestBeforeSendingAndRedactsSecrets() {
        AriaConfig config = new AriaConfig("127.0.0.1", 8765, Path.of("unused.token"), 3_000);
        AriaHttpClient client = new AriaHttpClient(config, () -> TEST_TOKEN, System::currentTimeMillis);

        AriaProtocolModels.PlayerMessageRequest huge = new AriaProtocolModels.PlayerMessageRequest();
        huge.requestId = "req-huge";
        huge.sessionId = "sess-1";
        huge.saveId = "save-1";
        huge.playerUuid = "player-1";
        huge.message = "x".repeat(ProtocolConstants.MAX_REQUEST_BYTES + 1024);

        AriaHttpClient.AriaHttpException ex =
                assertThrows(AriaHttpClient.AriaHttpException.class, () -> client.postTurnAsync(huge));
        assertEquals("payload_too_large", ex.errorCode());
        assertEquals(413, ex.httpStatus());

        String redacted = AriaHttpClient.redactSecrets(
                "Error with X-Aria-Token: " + TEST_TOKEN + " and Bearer supersecret123 raw=" + TEST_TOKEN,
                TEST_TOKEN);
        assertFalse(redacted.contains(TEST_TOKEN));
        assertFalse(redacted.contains("supersecret123"));
        assertTrue(redacted.contains("[REDACTED]"));
    }

    @Test
    void handlesUnauthorized401AndExponentialBackoffOn5xx() throws Exception {
        AtomicLong fakeClock = new AtomicLong(10_000L);
        int port = startStubServer(http -> {
            http.createContext("/v1/health", exchange -> {
                byte[] resp = "server error".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(503, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
            http.createContext("/v1/events", exchange -> {
                byte[] resp = "{\"error\":\"unauthorized\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(401, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            });
        });

        AriaConfig config = new AriaConfig("127.0.0.1", port, Path.of("unused.token"), 3_000);
        AriaHttpClient client = new AriaHttpClient(config, () -> TEST_TOKEN, fakeClock::get);

        assertFalse(client.isInBackoffWindow());
        AriaHttpClient.AriaHttpException healthErr =
                assertThrows(AriaHttpClient.AriaHttpException.class, client::fetchHealth);
        assertEquals(503, healthErr.httpStatus());
        assertTrue(client.isInBackoffWindow());
        assertEquals(500L, client.remainingBackoffMs());

        fakeClock.addAndGet(600L);
        assertFalse(client.isInBackoffWindow());

        AriaProtocolModels.EventBatchRequest batch = new AriaProtocolModels.EventBatchRequest();
        batch.sessionId = "sess-1";
        batch.saveId = "save-1";
        batch.playerUuid = "p1";
        AriaHttpClient.AriaHttpException authErr =
                assertThrows(AriaHttpClient.AriaHttpException.class, () -> client.postEvents(batch));
        assertEquals("unauthorized", authErr.errorCode());
        assertEquals(401, authErr.httpStatus());
    }
}
