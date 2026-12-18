package com.aria.companion.protocol;

import java.util.Locale;

/**
 * Supported OpenAI-compatible cloud provider presets for J2 in-game configuration.
 */
public enum CloudProviderPreset {
    OPENAI("openai", "OpenAI 官方", "https://api.openai.com/v1", "gpt-4.1-mini"),
    DEEPSEEK("deepseek", "DeepSeek（OpenAI 兼容）", "https://api.deepseek.com/v1", "deepseek-flash"),
    OPENAI_COMPATIBLE("openai_compatible", "自定义 OpenAI 兼容接口", "", "");

    private final String id;
    private final String displayNameZh;
    private final String defaultBaseUrl;
    private final String defaultModelId;

    CloudProviderPreset(String id, String displayNameZh, String defaultBaseUrl, String defaultModelId) {
        this.id = id;
        this.displayNameZh = displayNameZh;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultModelId = defaultModelId;
    }

    public String id() {
        return id;
    }

    public String displayNameZh() {
        return displayNameZh;
    }

    public String defaultBaseUrl() {
        return defaultBaseUrl;
    }

    public String defaultModelId() {
        return defaultModelId;
    }

    public boolean usesCustomEndpoint() {
        return this == OPENAI_COMPATIBLE;
    }

    public CloudProviderPreset next() {
        CloudProviderPreset[] values = values();
        return values[(ordinal() + 1) % values.length];
    }

    public static CloudProviderPreset fromId(String raw) {
        if (raw == null || raw.isBlank()) {
            return OPENAI;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        for (CloudProviderPreset preset : values()) {
            if (preset.id.equals(normalized) || preset.name().toLowerCase(Locale.ROOT).equals(normalized)) {
                return preset;
            }
        }
        return OPENAI_COMPATIBLE;
    }
}
