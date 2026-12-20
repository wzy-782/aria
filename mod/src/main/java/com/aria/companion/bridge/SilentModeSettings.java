package com.aria.companion.bridge;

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
import java.util.UUID;
import java.util.function.Supplier;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Player preference persistence for Aria silent (do-not-disturb) mode.
 *
 * <p>Invariants:
 * <ul>
 *   <li>Performs ZERO filesystem or FML I/O in static initializers or constructors.</li>
 *   <li>Lazily loads {@code <configDir>/aria-preferences.json} on first read, defaulting to {@code false}.</li>
 *   <li>Persists toggles atomically and safely falls back to {@code false} on malformed/unreadable JSON.</li>
 *   <li>NEVER references Minecraft client classes and never touches {@code aria-cloud.json}.</li>
 * </ul>
 */
public final class SilentModeSettings {

    public static final boolean DEFAULT_SILENT_MODE = false;
    public static final String CONFIG_FILE_NAME = "aria-preferences.json";

    private static final Logger LOGGER = LoggerFactory.getLogger("aria.bridge.silent_mode");
    private static final String FIELD_SILENT_MODE = "silent_mode";
    private static final Gson PRETTY_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .setPrettyPrinting()
            .create();

    private final Object lock = new Object();
    private final Supplier<Path> configFileSupplier;

    private boolean fileLoaded = false;
    private boolean silentMode = DEFAULT_SILENT_MODE;

    /**
     * Constructs a production settings instance without performing any I/O.
     */
    public SilentModeSettings() {
        this(SilentModeSettings::resolveProductionConfigPath);
    }

    /**
     * Constructs a testable settings instance without performing any I/O.
     */
    public SilentModeSettings(Supplier<Path> configFileSupplier) {
        this.configFileSupplier = configFileSupplier != null
                ? configFileSupplier
                : SilentModeSettings::resolveProductionConfigPath;
    }

    /**
     * Returns whether silent mode is enabled (lazily loaded from disk on first call),
     * safely defaulting to {@code false} when absent, malformed, or unreadable.
     */
    public boolean isSilentModeEnabled() {
        synchronized (lock) {
            ensureFileLoadedLocked();
            return silentMode;
        }
    }

    /**
     * Updates silent mode in memory immediately and atomically persists {@code aria-preferences.json}.
     */
    public void setSilentMode(boolean enabled) {
        synchronized (lock) {
            this.silentMode = enabled;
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
            this.silentMode = DEFAULT_SILENT_MODE;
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
        silentMode = readPreferenceQuietly(path);
    }

    private Path resolveConfigPathQuietly() {
        try {
            return configFileSupplier.get();
        } catch (Throwable ex) {
            LOGGER.warn("Failed to resolve silent mode settings path ({}); using fallback.",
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

    private static boolean readPreferenceQuietly(Path file) {
        if (file == null || !Files.exists(file)) {
            return DEFAULT_SILENT_MODE;
        }
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return DEFAULT_SILENT_MODE;
            }
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                LOGGER.warn("Ignoring non-object silent mode config {}; defaulting to false.", CONFIG_FILE_NAME);
                return DEFAULT_SILENT_MODE;
            }
            JsonObject obj = parsed.getAsJsonObject();
            if (!obj.has(FIELD_SILENT_MODE)) {
                return DEFAULT_SILENT_MODE;
            }
            JsonElement el = obj.get(FIELD_SILENT_MODE);
            if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isBoolean()) {
                LOGGER.warn("Non-boolean '{}' field in {}; defaulting to false.", FIELD_SILENT_MODE, CONFIG_FILE_NAME);
                return DEFAULT_SILENT_MODE;
            }
            return el.getAsBoolean();
        } catch (IOException | JsonParseException | IllegalStateException | SecurityException ex) {
            LOGGER.warn("Failed to read silent mode config {}; defaulting to false ({}).",
                    CONFIG_FILE_NAME, ex.getClass().getSimpleName());
            return DEFAULT_SILENT_MODE;
        }
    }

    private static void writePreferenceAtomicallyQuietly(Path file, boolean enabled) {
        if (file == null) {
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty(FIELD_SILENT_MODE, enabled);
        String serialized = PRETTY_GSON.toJson(json) + "\n";

        Path absolute = file.toAbsolutePath();
        Path parent = absolute.getParent();
        Path fileName = absolute.getFileName();
        String baseName = fileName != null ? fileName.toString() : CONFIG_FILE_NAME;
        Path tmpFile = null;
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
            String tmpName = baseName + ".tmp." + UUID.randomUUID();
            tmpFile = parent == null ? Path.of(tmpName) : parent.resolve(tmpName);
            Files.writeString(tmpFile, serialized, StandardCharsets.UTF_8);
            try {
                Files.move(
                        tmpFile,
                        absolute,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmpFile, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
            tmpFile = null;
        } catch (IOException | SecurityException ex) {
            LOGGER.warn("Failed to persist silent mode config {} ({}).",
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
