package com.aria.companion.protocol;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

public final class ProtocolConstants {
    public static final String SCHEMA_VERSION = "1.0.0";
    public static final int MAX_REQUEST_BYTES = 262_144;
    public static final String AUTH_HEADER = "X-Aria-Token";
    public static final String MOD_ID = "aria";

    public static final Gson GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .create();

    private ProtocolConstants() {}
}
