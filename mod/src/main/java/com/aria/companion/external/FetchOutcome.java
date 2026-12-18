package com.aria.companion.external;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Normalized outcome of a safe, bounded external HTTP GET request.
 */
public record FetchOutcome(
        Status status,
        int httpStatus,
        URI finalUri,
        String contentType,
        String bodyText,
        Map<String, List<String>> headers,
        String detail) {

    public enum Status {
        OK,
        NOT_FOUND,
        RATE_LIMITED,
        BLOCKED_BOT_CHALLENGE,
        BLOCKED_ROBOTS,
        BLOCKED_POLICY,
        BODY_TOO_LARGE,
        BAD_CONTENT_TYPE,
        REDIRECT_LIMIT,
        OFFLINE_OR_IO,
        TIMEOUT,
        REQUEST_BUDGET_EXCEEDED,
        CANCELLED,
        HTTP_ERROR
    }

    public FetchOutcome {
        status = status == null ? Status.HTTP_ERROR : status;
        contentType = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        bodyText = bodyText == null ? "" : bodyText;
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        detail = detail == null ? "" : detail.trim();
    }

    public boolean isOk() {
        return status == Status.OK;
    }

    public static FetchOutcome ok(
            int httpStatus,
            URI finalUri,
            String contentType,
            String bodyText,
            Map<String, List<String>> headers) {
        return new FetchOutcome(Status.OK, httpStatus, finalUri, contentType, bodyText, headers, "");
    }

    public static FetchOutcome failure(Status status, int httpStatus, URI uri, String detail) {
        return new FetchOutcome(status, httpStatus, uri, "", "", Map.of(), detail);
    }

    public static FetchOutcome failure(Status status, String detail) {
        return new FetchOutcome(status, 0, null, "", "", Map.of(), detail);
    }

    public String firstHeader(String name) {
        if (name == null || headers.isEmpty()) {
            return "";
        }
        String target = name.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().toLowerCase(Locale.ROOT).equals(target)) {
                List<String> values = entry.getValue();
                if (values != null && !values.isEmpty() && values.get(0) != null) {
                    return values.get(0).trim();
                }
            }
        }
        return "";
    }
}
