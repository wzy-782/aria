package com.aria.companion.external;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Policy and player-preference settings for Wave 2 external official-documentation retrieval.
 *
 * <p>Resolution order (highest priority first):
 * <ol>
 *   <li>JVM system property {@value #SYS_PROP_ENABLED}</li>
 *   <li>Environment variable {@value #ENV_VAR_ENABLED}</li>
 *   <li>Player preference persisted in {@code <configDir>/aria-external-knowledge.json}</li>
 *   <li>{@link #DEFAULT_ENABLED} ({@code true})</li>
 * </ol>
 *
 * <p>Invariants:
 * <ul>
 *   <li>Performs ZERO filesystem, FML, or environment I/O in static initializers or constructors.</li>
 *   <li>Lazily loads the persisted JSON preference on first read when no launch override is active.</li>
 *   <li>Persists player toggles atomically and applies changes immediately without restart.</li>
 *   <li>NEVER references Minecraft client classes and never touches {@code aria-cloud.json}.</li>
 * </ul>
 */
public final class ExternalKnowledgeSettings {

    public static final boolean DEFAULT_ENABLED = true;
    public static final String SYS_PROP_ENABLED = "aria.externalKnowledge.enabled";
    public static final String ENV_VAR_ENABLED = "ARIA_EXTERNAL_KNOWLEDGE_ENABLED";
    public static final String CONFIG_FILE_NAME = "aria-external-knowledge.json";

    private static final Logger LOGGER = LoggerFactory.getLogger("aria.external.settings");
    private static final String FIELD_ENABLED = "enabled";
    private static final Gson PRETTY_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .setPrettyPrinting()
            .create();

    // ZERO I/O in static initializer: only stores method references.
    private static final ExternalKnowledgeSettings PRODUCTION_SHARED = new ExternalKnowledgeSettings(
            ExternalKnowledgeSettings::resolveProductionConfigPath,
            System::getProperty,
            System::getenv);

    private static volatile ExternalKnowledgeSettings sharedOverride = null;

    private final Object lock = new Object();
    private final Supplier<Path> configFileSupplier;
    private final Function<String, String> sysPropGetter;
    private final Function<String, String> envGetter;

    private boolean fileLoaded = false;
    private Boolean persistedPlayerPreference = null;

    /**
     * Constructs a testable settings instance without performing any I/O.
     */
    public ExternalKnowledgeSettings(
            Supplier<Path> configFileSupplier,
            Function<String, String> sysPropGetter,
            Function<String, String> envGetter) {
        this.configFileSupplier = configFileSupplier != null
                ? configFileSupplier
                : ExternalKnowledgeSettings::resolveProductionConfigPath;
        this.sysPropGetter = sysPropGetter != null ? sysPropGetter : System::getProperty;
        this.envGetter = envGetter != null ? envGetter : System::getenv;
    }

    public static ExternalKnowledgeSettings shared() {
        ExternalKnowledgeSettings override = sharedOverride;
        return override != null ? override : PRODUCTION_SHARED;
    }

    public static boolean isEffectivelyEnabledShared() {
        return shared().isEffectivelyEnabled();
    }

    public static boolean isPlayerPreferenceEnabledShared() {
        return shared().isPlayerPreferenceEnabled();
    }

    public static void setPlayerPreferenceEnabledShared(boolean enabled) {
        shared().setPlayerEnabled(enabled);
    }

    public static boolean isOverriddenByEnvironmentOrPropertyShared() {
        return shared().isOverriddenByEnvironmentOrProperty();
    }

    public static Optional<Boolean> getOverrideValueShared() {
        return shared().getEnvironmentOrPropertyOverride();
    }

    /**
     * Installs an isolated settings instance as {@link #shared()} for automated tests so tests
     * never touch the real {@code config/aria-external-knowledge.json} file. Pass {@code null}
     * (or call {@link #resetSharedForTesting()}) in {@code @AfterEach} to restore production state.
     */
    public static void setSharedOverrideForTesting(ExternalKnowledgeSettings overrideOrNull) {
        sharedOverride = overrideOrNull;
    }

    public static void resetSharedForTesting() {
        sharedOverride = null;
    }

    /**
     * Evaluates effective availability using the strict resolution order:
     * system property -> environment variable -> saved JSON preference -> {@link #DEFAULT_ENABLED}.
     */
    public boolean isEffectivelyEnabled() {
        Optional<Boolean> launchOverride = getEnvironmentOrPropertyOverride();
        if (launchOverride.isPresent()) {
            return launchOverride.get();
        }
        return isPlayerPreferenceEnabled();
    }

    /**
     * Returns whether either the system property or environment variable currently overrides
     * the player's saved preference.
     */
    public boolean isOverriddenByEnvironmentOrProperty() {
        return getEnvironmentOrPropertyOverride().isPresent();
    }

    /**
     * Returns the parsed override value from system property (higher priority) or environment
     * variable, or {@link Optional#empty()} if neither is set to a recognized boolean value.
     */
    public Optional<Boolean> getEnvironmentOrPropertyOverride() {
        Boolean sysProp = parseBooleanFlag(safeGet(sysPropGetter, SYS_PROP_ENABLED), SYS_PROP_ENABLED);
        if (sysProp != null) {
            return Optional.of(sysProp);
        }
        Boolean envVar = parseBooleanFlag(safeGet(envGetter, ENV_VAR_ENABLED), ENV_VAR_ENABLED);
        if (envVar != null) {
            return Optional.of(envVar);
        }
        return Optional.empty();
    }

    /**
     * Returns the player's saved preference (lazily loaded on first call), falling back to
     * {@link #DEFAULT_ENABLED} when no saved file exists or the file cannot be parsed.
     */
    public boolean isPlayerPreferenceEnabled() {
        synchronized (lock) {
            ensureFileLoadedLocked();
            return persistedPlayerPreference != null ? persistedPlayerPreference : DEFAULT_ENABLED;
        }
    }

    /**
     * Updates the player's preference in memory immediately and atomically writes
     * {@code aria-external-knowledge.json}. Takes effect immediately without restart.
     */
    public void setPlayerEnabled(boolean enabled) {
        synchronized (lock) {
            this.persistedPlayerPreference = enabled;
            this.fileLoaded = true;
            writePreferenceAtomicallyQuietly(resolveConfigPathQuietly(), enabled);
        }
    }

    /**
     * Discards the cached file state so the next read reloads from disk.
     */
    public void reloadFromDisk() {
        synchronized (lock) {
            this.fileLoaded = false;
            this.persistedPlayerPreference = null;
        }
    }

    /**
     * Lazily resolves the configured file path without performing file I/O.
     */
    public Path resolvedConfigPath() {
        return resolveConfigPathQuietly();
    }

    private void ensureFileLoadedLocked() {
        if (fileLoaded) {
            return;
        }
        fileLoaded = true;
        Path path = resolveConfigPathQuietly();
        persistedPlayerPreference = readPreferenceQuietly(path);
    }

    private Path resolveConfigPathQuietly() {
        try {
            return configFileSupplier.get();
        } catch (Throwable ex) {
            LOGGER.warn("Failed to resolve external knowledge settings path ({}); using fallback.",
                    ex.getClass().getSimpleName());
            return Path.of("config", CONFIG_FILE_NAME);
        }
    }

    private static Path resolveProductionConfigPath() {
        try {
            Path configDir = FMLPaths.CONFIGDIR.get();
            if (configDir != null) {
                return configDir.resolve(CONFIG_FILE_NAME);
            }
        } catch (Throwable ignored) {
            // Outside FML runtime (e.g., plain JUnit tests), fall back to local config directory.
        }
        return Path.of("config", CONFIG_FILE_NAME);
    }

    private static String safeGet(Function<String, String> getter, String key) {
        try {
            return getter.apply(key);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static Boolean parseBooleanFlag(String raw, String sourceName) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return null;
        }
        return switch (normalized) {
            case "true", "1", "yes", "on" -> Boolean.TRUE;
            case "false", "0", "no", "off" -> Boolean.FALSE;
            default -> {
                LOGGER.warn("Unrecognized boolean flag for {}; failing closed (disabled).", sourceName);
                yield Boolean.FALSE;
            }
        };
    }

    private static Boolean readPreferenceQuietly(Path file) {
        if (file == null || !Files.exists(file)) {
            return null;
        }
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return null;
            }
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                LOGGER.warn("Ignoring non-object external knowledge config {}; using default.", CONFIG_FILE_NAME);
                return null;
            }
            JsonObject obj = parsed.getAsJsonObject();
            if (!obj.has(FIELD_ENABLED)) {
                return null;
            }
            JsonElement el = obj.get(FIELD_ENABLED);
            if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) {
                LOGGER.warn("Non-boolean '{}' field in {}; failing closed (disabled).", FIELD_ENABLED, CONFIG_FILE_NAME);
                return Boolean.FALSE;
            }
            return el.getAsBoolean();
        } catch (IOException | JsonParseException | IllegalStateException ex) {
            LOGGER.warn("Failed to read external knowledge config {}; using default ({}).",
                    CONFIG_FILE_NAME, ex.getClass().getSimpleName());
            return null;
        }
    }

    private static void writePreferenceAtomicallyQuietly(Path file, boolean enabled) {
        if (file == null) {
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty(FIELD_ENABLED, enabled);
        String serialized = PRETTY_GSON.toJson(json) + "\n";

        Path absolute = file.toAbsolutePath();
        Path parent = absolute.getParent();
        Path tmpFile = null;
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
            String tmpName = file.getFileName().toString() + ".tmp." + UUID.randomUUID();
            tmpFile = parent == null ? Path.of(tmpName) : parent.resolve(tmpName);
            Files.writeString(tmpFile, serialized, StandardCharsets.UTF_8);
            try {
                Files.move(tmpFile, absolute,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmpFile, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
            tmpFile = null;
        } catch (IOException ex) {
            LOGGER.warn("Failed to persist external knowledge config {} ({}).",
                    CONFIG_FILE_NAME, ex.getClass().getSimpleName());
        } finally {
            if (tmpFile != null) {
                try {
                    Files.deleteIfExists(tmpFile);
                } catch (IOException ignored) {
                    // Best-effort cleanup of temp file.
                }
            }
        }
    }
}
