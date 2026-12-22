package com.aria.companion.providers;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/** Diagnostic copies only. Never accept headers, endpoint URLs or raw provider error bodies. */
final class ModelWireTrace {
    private static final Set<String> PRIVATE = Set.of("encrypted_content", "reasoning_content", "analysis",
            "authorization", "api_key", "apikey", "access_token", "password", "player_uuid", "player_name",
            "save_id", "session_id", "coordinates", "position", "x", "y", "z", "seed");

    private ModelWireTrace() {}

    static void request(Consumer<String> sink, boolean responses, byte[] bytes, String secret) {
        if (sink == null) return;
        try {
            JsonElement payload = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
            sink.accept("POST " + (responses ? "/responses" : "/chat/completions") + " bytes=" + bytes.length
                    + "\n" + clean(payload, secret, 0));
        } catch (RuntimeException ignored) {
            sink.accept("[request unavailable]");
        }
    }

    // Only retain normal assistant output from the normalized completion, not private reasoning or metadata.
    static void answer(Consumer<String> sink, String body, String secret) {
        if (sink == null) return;
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonObject message = root.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message");
            JsonObject out = new JsonObject();
            out.add("reported_model", root.get("model"));
            if (message.get("content") != null && message.get("content").isJsonPrimitive()) {
                out.add("content", message.get("content"));
            }
            out.add("tool_calls", message.get("tool_calls"));
            sink.accept("Assistant\n" + clean(out, secret, 0));
        } catch (RuntimeException ignored) {
            sink.accept("[answer unavailable]");
        }
    }

    private static JsonElement clean(JsonElement value, String secret, int depth) {
        if (depth > 32) throw new IllegalArgumentException();
        if (value.isJsonObject()) {
            JsonObject obj = value.getAsJsonObject();
            JsonObject copy = new JsonObject();
            if (obj.has("type") && obj.get("type").isJsonPrimitive()
                    && "reasoning".equalsIgnoreCase(obj.get("type").getAsString().trim())) {
                copy.addProperty("type", "reasoning");
                copy.addProperty("omitted", true);
                return copy;
            }
            for (var entry : obj.entrySet()) {
                String key = SecretRedactor.redact(entry.getKey(), secret);
                if (key.equals("id") && obj.has("type") && obj.get("type").isJsonPrimitive()
                        && Set.of("function_call", "message").contains(obj.get("type").getAsString())) continue;
                if (PRIVATE.contains(key.toLowerCase(Locale.ROOT))) copy.addProperty(key, SecretRedactor.REDACTED);
                else copy.add(key, clean(entry.getValue(), secret, depth + 1));
            }
            return copy;
        }
        if (value.isJsonArray()) {
            JsonArray copy = new JsonArray();
            for (JsonElement item : value.getAsJsonArray()) copy.add(clean(item, secret, depth + 1));
            return copy;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return value;
        String text = value.getAsString();
        // User context, arguments and results can themselves be JSON encoded as strings.
        String trimmed = text.stripLeading();
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            try {
                JsonElement nested = JsonParser.parseString(text);
                if (nested.isJsonObject() || nested.isJsonArray()) text = clean(nested, secret, depth + 1).toString();
            } catch (com.google.gson.JsonParseException ignored) {
                // Ordinary prose may start with a bracket.
            }
        }
        return new com.google.gson.JsonPrimitive(SecretRedactor.redact(text, secret));
    }
}
