package com.aria.companion.protocol;

/**
 * Storage lifetime classification for user-supplied API credentials.
 * J2 defaults strictly to {@link #SESSION_ONLY} (in-memory only; never written to disk,
 * saves, logs, or modpack configs) and never invents insecure custom encryption.
 */
public enum CredentialStorageMode {
    SESSION_ONLY("仅本次会话内存暂存（关闭游戏自动清空，绝不写入存档/日志/整合包）");

    private final String descriptionZh;

    CredentialStorageMode(String descriptionZh) {
        this.descriptionZh = descriptionZh;
    }

    public String descriptionZh() {
        return descriptionZh;
    }
}
