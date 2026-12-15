package com.aria.companion.protocol;

public enum ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED_LIVE,
    CONNECTED_FAKE,
    DEGRADED,
    OFFLINE
}
