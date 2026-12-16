package com.aria.companion.game;

import com.aria.companion.protocol.InstalledModMetadata;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IConfigurable;
import net.neoforged.neoforgespi.language.IModFileInfo;
import net.neoforged.neoforgespi.language.IModInfo;

/**
 * Common-safe NeoForge {@link ModList} metadata extractor producing privacy-safe
 * {@link InstalledModMetadata} entries without touching disk JARs, client-only classes, or
 * filesystem paths.
 *
 * <p>Degrades safely outside FML (such as standalone JUnit tests) when {@link ModList#get()} is
 * {@code null} or throws, and caches stable captured metadata keyed by {@link ModList} instance.
 */
public final class InstalledModMetadataCapture {
    private static final String MISSING_DESCRIPTION_MARKER = "MISSING DESCRIPTION";
    private static final int MAX_CACHED_AUTHORS = 12;

    private static final Pattern PATH_OR_JAR_PATTERN = Pattern.compile(
            "(?i)(?:file://\\S*|jar:\\S*|[a-z]:[\\\\/]\\S+|/(?:home|users|root|tmp|var|opt|etc|mnt|srv)/\\S*|\\S+\\.jar(?:!/\\S*)?)");

    private static volatile CachedCapture cachedCapture;

    private InstalledModMetadataCapture() {}

    /**
     * Captures metadata for all installed mods from {@link ModList#get()}, returning an immutable
     * list sorted by {@code modId}, or an empty list if FML / {@link ModList} is unavailable.
     */
    public static List<InstalledModMetadata> captureInstalledMods() {
        return captureFromSupplier(ModList::get);
    }

    /**
     * Captures metadata from an explicit {@link ModList} supplier with static caching, degrading
     * safely to an empty list when the supplier returns {@code null} or throws.
     */
    public static List<InstalledModMetadata> captureFromSupplier(Supplier<ModList> supplier) {
        if (supplier == null) {
            return List.of();
        }
        ModList modList;
        try {
            modList = supplier.get();
        } catch (Throwable ignored) {
            return List.of();
        }
        if (modList == null) {
            return List.of();
        }
        CachedCapture current = cachedCapture;
        if (current != null && current.matches(modList)) {
            return current.mods();
        }
        CapturedBundle captured = extractFromModList(modList);
        if (!captured.mods().isEmpty()) {
            cachedCapture = new CachedCapture(
                    new WeakReference<>(modList),
                    captured.rawModCount(),
                    captured.minecraftVersion(),
                    captured.neoforgeVersion(),
                    captured.mods());
        }
        return captured.mods();
    }

    /**
     * Captures installed mods from {@link ModList#get()} if available, or returns minimal
     * {@code metadataPresent=false} entries for the given fallback mod IDs when FML is unavailable.
     */
    public static List<InstalledModMetadata> captureOrMinimalFallback(Collection<String> fallbackModIds) {
        return captureOrMinimalFallback(ModList::get, fallbackModIds);
    }

    /**
     * Captures installed mods from an explicit {@link ModList} supplier if available, or returns
     * minimal {@code metadataPresent=false} entries when the supplier returns {@code null} or throws.
     */
    public static List<InstalledModMetadata> captureOrMinimalFallback(
            Supplier<ModList> supplier, Collection<String> fallbackModIds) {
        List<InstalledModMetadata> live = captureFromSupplier(supplier);
        if (!live.isEmpty()) {
            return live;
        }
        if (fallbackModIds == null || fallbackModIds.isEmpty()) {
            return List.of();
        }
        Set<String> uniqueIds = new LinkedHashSet<>();
        for (String id : fallbackModIds) {
            String clean = InstalledModMetadata.sanitizeToken(id, 80).toLowerCase(Locale.ROOT);
            if (!clean.isEmpty()) {
                uniqueIds.add(clean);
            }
        }
        if (uniqueIds.isEmpty()) {
            return List.of();
        }
        List<InstalledModMetadata> out = new ArrayList<>(uniqueIds.size());
        for (String id : uniqueIds) {
            out.add(minimalUnavailableEntry(id));
        }
        out.sort(Comparator.comparing(InstalledModMetadata::modId));
        return List.copyOf(out);
    }

    /**
     * Builds a minimal unconfirmed placeholder entry when FML container metadata is unavailable.
     */
    public static InstalledModMetadata minimalUnavailableEntry(String modId) {
        String cleanId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
        return InstalledModMetadata.minimal(
                cleanId,
                cleanId,
                "",
                "",
                "",
                false);
    }

    /**
     * Returns the dynamically discovered Minecraft version from {@link ModList}, or {@code ""} if
     * unavailable. Never hardcoded.
     */
    public static String captureMinecraftVersion() {
        ModList modList = safeGetModList();
        if (modList == null) {
            return "";
        }
        CachedCapture current = cachedCapture;
        if (current != null && current.matches(modList)) {
            return current.minecraftVersion();
        }
        captureInstalledMods();
        CachedCapture refreshed = cachedCapture;
        if (refreshed != null && refreshed.matches(modList)) {
            return refreshed.minecraftVersion();
        }
        return resolveContainerVersion(modList, List.of(), "minecraft");
    }

    /**
     * Returns the dynamically discovered NeoForge version from {@link ModList}, or {@code ""} if
     * unavailable. Never hardcoded.
     */
    public static String captureNeoForgeVersion() {
        ModList modList = safeGetModList();
        if (modList == null) {
            return "";
        }
        CachedCapture current = cachedCapture;
        if (current != null && current.matches(modList)) {
            return current.neoforgeVersion();
        }
        captureInstalledMods();
        CachedCapture refreshed = cachedCapture;
        if (refreshed != null && refreshed.matches(modList)) {
            return refreshed.neoforgeVersion();
        }
        return resolveContainerVersion(modList, List.of(), "neoforge");
    }

    public static List<InstalledModMetadata> captureFromModInfos(Collection<? extends IModInfo> modInfos) {
        return captureFromModInfos(modInfos, null, null);
    }

    public static List<InstalledModMetadata> captureFromModInfos(
            Collection<? extends IModInfo> modInfos,
            String explicitMcVersion,
            String explicitNeoVersion) {
        return extractFromModInfos(null, modInfos, explicitMcVersion, explicitNeoVersion).mods();
    }

    public static void clearCache() {
        cachedCapture = null;
    }

    private static ModList safeGetModList() {
        try {
            return ModList.get();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static CapturedBundle extractFromModList(ModList modList) {
        List<IModInfo> rawMods;
        try {
            rawMods = modList.getMods();
        } catch (Throwable ignored) {
            return new CapturedBundle(0, "", "", List.of());
        }
        return extractFromModInfos(modList, rawMods, null, null);
    }

    private static CapturedBundle extractFromModInfos(
            ModList modListOrNull,
            Collection<? extends IModInfo> rawMods,
            String explicitMcVersion,
            String explicitNeoVersion) {
        if (rawMods == null || rawMods.isEmpty()) {
            String mc = cleanVersionToken(explicitMcVersion);
            String neo = cleanVersionToken(explicitNeoVersion);
            return new CapturedBundle(0, mc, neo, List.of());
        }
        List<IModInfo> modListCopy = new ArrayList<>();
        for (IModInfo info : rawMods) {
            if (info != null) {
                modListCopy.add(info);
            }
        }
        if (modListCopy.isEmpty()) {
            String mc = cleanVersionToken(explicitMcVersion);
            String neo = cleanVersionToken(explicitNeoVersion);
            return new CapturedBundle(0, mc, neo, List.of());
        }

        String mcVersion = cleanVersionToken(explicitMcVersion);
        if (mcVersion.isEmpty()) {
            mcVersion = resolveContainerVersion(modListOrNull, modListCopy, "minecraft");
        }
        String neoVersion = cleanVersionToken(explicitNeoVersion);
        if (neoVersion.isEmpty()) {
            neoVersion = resolveContainerVersion(modListOrNull, modListCopy, "neoforge");
        }

        List<InstalledModMetadata> out = new ArrayList<>(modListCopy.size());
        for (IModInfo info : modListCopy) {
            InstalledModMetadata meta = extractSingleMod(info, mcVersion, neoVersion);
            if (meta != null && !meta.modId().isEmpty()) {
                out.add(meta);
            }
        }
        out.sort(Comparator.comparing(InstalledModMetadata::modId));
        return new CapturedBundle(modListCopy.size(), mcVersion, neoVersion, List.copyOf(out));
    }

    private static InstalledModMetadata extractSingleMod(
            IModInfo info, String mcVersion, String neoVersion) {
        String modId = safeString(() -> info.getModId());
        modId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
        if (modId.isEmpty()) {
            return null;
        }

        String rawDisplay = scrubLocalPaths(safeString(() -> info.getDisplayName()));
        String displayName = rawDisplay.isEmpty() ? modId : rawDisplay;

        String version = "";
        try {
            if (info.getVersion() != null) {
                version = cleanVersionToken(info.getVersion().toString());
            }
        } catch (Throwable ignored) {
            version = "";
        }

        String description = extractDescription(info);
        List<String> authors = extractAuthors(info);
        List<String> namespaces = extractNamespaces(info, modId);

        IModFileInfo owningFile = null;
        try {
            owningFile = info.getOwningFile();
        } catch (Throwable ignored) {
            owningFile = null;
        }

        String loader = extractLoader(info, owningFile, neoVersion);
        String moduleName = extractModuleName(owningFile, modId);

        UrlBundle urls = extractPublicUrls(info, owningFile);

        return new InstalledModMetadata(
                modId,
                displayName,
                version,
                mcVersion,
                loader,
                description,
                authors,
                namespaces,
                urls.homepageUrl(),
                urls.docsUrl(),
                urls.issueTrackerUrl(),
                urls.extraUrls(),
                moduleName,
                true,
                "CONFIRMED_MODLIST");
    }

    private static String extractDescription(IModInfo info) {
        String desc = safeString(() -> info.getDescription());
        if (desc.isEmpty() || MISSING_DESCRIPTION_MARKER.equalsIgnoreCase(desc.trim())) {
            return "";
        }
        return scrubLocalPaths(desc);
    }

    private static List<String> extractAuthors(IModInfo info) {
        Object raw = readConfigElement(safeModConfig(info), "authors").orElse(null);
        if (raw == null) {
            try {
                Map<String, Object> props = info.getModProperties();
                if (props != null) {
                    raw = props.get("authors");
                }
            } catch (Throwable ignored) {
                raw = null;
            }
        }
        if (raw == null) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        if (raw instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (out.size() >= MAX_CACHED_AUTHORS) {
                    break;
                }
                if (item instanceof CharSequence cs) {
                    addCleanedAuthor(cs.toString(), out);
                }
            }
        } else if (raw instanceof Object[] arr) {
            for (Object item : arr) {
                if (out.size() >= MAX_CACHED_AUTHORS) {
                    break;
                }
                if (item instanceof CharSequence cs) {
                    addCleanedAuthor(cs.toString(), out);
                }
            }
        } else if (raw instanceof CharSequence cs) {
            String[] split = cs.toString().split("[,;\\n]+");
            for (String part : split) {
                if (out.size() >= MAX_CACHED_AUTHORS) {
                    break;
                }
                addCleanedAuthor(part, out);
            }
        }
        return List.copyOf(out);
    }

    private static void addCleanedAuthor(String raw, Set<String> out) {
        String clean = InstalledModMetadata.sanitizeInline(scrubLocalPaths(raw), 80);
        if (!clean.isEmpty()) {
            out.add(clean);
        }
    }

    private static List<String> extractNamespaces(IModInfo info, String modId) {
        Set<String> out = new LinkedHashSet<>();
        out.add(modId);
        String ns = InstalledModMetadata.sanitizeToken(safeString(() -> info.getNamespace()), 64)
                .toLowerCase(Locale.ROOT);
        if (!ns.isEmpty()) {
            out.add(ns);
        }
        Optional<Object> extraNs = readConfigElement(safeModConfig(info), "declaredNamespaces");
        if (extraNs.isEmpty()) {
            extraNs = readConfigElement(safeModConfig(info), "namespaces");
        }
        extraNs.ifPresent(val -> {
            if (val instanceof Collection<?> col) {
                for (Object item : col) {
                    if (item instanceof CharSequence cs) {
                        String token = InstalledModMetadata.sanitizeToken(cs.toString(), 64)
                                .toLowerCase(Locale.ROOT);
                        if (!token.isEmpty()) {
                            out.add(token);
                        }
                    }
                }
            } else if (val instanceof CharSequence cs) {
                for (String part : cs.toString().split("[,;\\s]+")) {
                    String token = InstalledModMetadata.sanitizeToken(part, 64).toLowerCase(Locale.ROOT);
                    if (!token.isEmpty()) {
                        out.add(token);
                    }
                }
            }
        });
        return List.copyOf(out);
    }

    private static String extractLoader(IModInfo info, IModFileInfo owningFile, String neoVersion) {
        Set<String> langNames = new LinkedHashSet<>();
        if (owningFile != null) {
            try {
                List<IModFileInfo.LanguageSpec> specs = owningFile.requiredLanguageLoaders();
                if (specs != null) {
                    for (IModFileInfo.LanguageSpec spec : specs) {
                        if (spec != null && spec.languageName() != null) {
                            String name = InstalledModMetadata.sanitizeToken(spec.languageName(), 24)
                                    .toLowerCase(Locale.ROOT);
                            if (!name.isEmpty()) {
                                langNames.add(name);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Fall back cleanly below.
            }
        }
        if (langNames.isEmpty()) {
            try {
                Optional<Object> modLoaderCfg = readConfigElement(
                        owningFile != null ? safeFileConfig(owningFile) : null, "modLoader");
                if (modLoaderCfg.isPresent() && modLoaderCfg.get() instanceof CharSequence cs) {
                    String name = InstalledModMetadata.sanitizeToken(cs.toString(), 24)
                            .toLowerCase(Locale.ROOT);
                    if (!name.isEmpty()) {
                        langNames.add(name);
                    }
                }
            } catch (Throwable ignored) {
                // Keep empty.
            }
        }
        String base = neoVersion.isEmpty() ? "neoforge" : "neoforge-" + neoVersion;
        if (langNames.isEmpty()) {
            return InstalledModMetadata.sanitizeInline(base, 40).toLowerCase(Locale.ROOT);
        }
        String primaryLang = langNames.iterator().next();
        String combined = base + " (" + primaryLang + ")";
        if (combined.length() <= 40) {
            return combined;
        }
        String slash = base + "/" + primaryLang;
        if (slash.length() <= 40) {
            return slash;
        }
        return InstalledModMetadata.sanitizeInline(base, 40).toLowerCase(Locale.ROOT);
    }

    private static String extractModuleName(IModFileInfo owningFile, String modId) {
        if (owningFile == null) {
            return "";
        }
        try {
            String raw = owningFile.moduleName();
            if (raw == null || raw.isBlank()) {
                return "";
            }
            String scrubbed = scrubLocalPaths(raw);
            if ("[redacted]".equals(scrubbed) || scrubbed.toLowerCase(Locale.ROOT).contains(".jar")) {
                return "";
            }
            String clean = InstalledModMetadata.sanitizeToken(scrubbed, 128);
            return clean.isEmpty() ? "" : clean;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static UrlBundle extractPublicUrls(IModInfo info, IModFileInfo owningFile) {
        IConfigurable modCfg = safeModConfig(info);
        IConfigurable fileCfg = safeFileConfig(owningFile);

        List<String> homepageCandidates = new ArrayList<>();
        try {
            Optional<URL> modUrl = info.getModURL();
            if (modUrl != null && modUrl.isPresent()) {
                addIfSafeUrl(modUrl.get(), homepageCandidates);
            }
        } catch (Throwable ignored) {
            // Defensive against faulty mod info implementations.
        }
        collectConfigUrls(modCfg, homepageCandidates, "displayURL", "displayUrl", "modUrl", "modURL", "homepageURL", "homepageUrl");
        collectConfigUrls(fileCfg, homepageCandidates, "displayURL", "displayUrl", "modUrl", "modURL", "homepageURL", "homepageUrl");

        List<String> docsCandidates = new ArrayList<>();
        collectConfigUrls(modCfg, docsCandidates, "docsURL", "docsUrl", "wikiURL", "wikiUrl", "documentationURL");
        collectConfigUrls(fileCfg, docsCandidates, "docsURL", "docsUrl", "wikiURL", "wikiUrl", "documentationURL");

        List<String> issueCandidates = new ArrayList<>();
        collectConfigUrls(modCfg, issueCandidates, "issueTrackerURL", "issueTrackerUrl", "issueURL");
        collectConfigUrls(fileCfg, issueCandidates, "issueTrackerURL", "issueTrackerUrl", "issueURL");

        List<String> extraCandidates = new ArrayList<>();
        extraCandidates.addAll(homepageCandidates);
        extraCandidates.addAll(docsCandidates);
        extraCandidates.addAll(issueCandidates);
        try {
            Optional<URL> updateUrl = info.getUpdateURL();
            if (updateUrl != null && updateUrl.isPresent()) {
                addIfSafeUrl(updateUrl.get(), extraCandidates);
            }
        } catch (Throwable ignored) {
            // Defensive against faulty mod info implementations.
        }
        collectConfigUrls(modCfg, extraCandidates, "updateURL", "updateUrl", "updateJSONURL", "sourceURL", "sourceUrl");
        collectConfigUrls(fileCfg, extraCandidates, "updateURL", "updateUrl", "updateJSONURL", "sourceURL", "sourceUrl");

        String homepage = homepageCandidates.isEmpty() ? "" : homepageCandidates.get(0);
        String docs = docsCandidates.isEmpty() ? "" : docsCandidates.get(0);
        String issues = issueCandidates.isEmpty() ? "" : issueCandidates.get(0);
        return new UrlBundle(homepage, docs, issues, List.copyOf(extraCandidates));
    }

    private static void collectConfigUrls(IConfigurable cfg, List<String> dest, String... keys) {
        if (cfg == null) {
            return;
        }
        for (String key : keys) {
            Optional<Object> raw = readConfigElement(cfg, key);
            if (raw.isPresent()) {
                addIfSafeUrl(raw.get(), dest);
            }
        }
    }

    private static void addIfSafeUrl(Object raw, List<String> dest) {
        String candidate = null;
        if (raw instanceof URL url) {
            candidate = url.toExternalForm();
        } else if (raw instanceof CharSequence cs) {
            candidate = cs.toString();
        }
        if (candidate == null || candidate.isBlank()) {
            return;
        }
        String sanitized = sanitizeSafePublicUrl(candidate);
        if (!sanitized.isEmpty() && !dest.contains(sanitized)) {
            dest.add(sanitized);
        }
    }

    static String sanitizeSafePublicUrl(String rawUrl) {
        String safe = InstalledModMetadata.sanitizePublicHttpUrl(rawUrl);
        if (safe.isEmpty()) {
            return "";
        }
        String lower = safe.toLowerCase(Locale.ROOT);
        if (lower.contains(".jar")
                || lower.contains("!/")
                || lower.contains("\\")
                || lower.contains("file://")
                || lower.contains("/home/")
                || lower.contains("/users/")
                || lower.contains("access_token=")
                || lower.contains("bearer=")
                || lower.contains("session=")
                || lower.contains("session_id=")
                || lower.contains("credential=")
                || lower.contains("auth=")) {
            return "";
        }
        try {
            java.net.URI uri = java.net.URI.create(safe);
            int port = uri.getPort();
            if (port != -1 && (port < 1 || port > 65535)) {
                return "";
            }
        } catch (IllegalArgumentException ex) {
            return "";
        }
        return safe;
    }

    private static String resolveContainerVersion(
            ModList modListOrNull, List<IModInfo> mods, String targetModId) {
        if (mods != null) {
            for (IModInfo info : mods) {
                if (info == null) {
                    continue;
                }
                String id = safeString(() -> info.getModId());
                if (targetModId.equalsIgnoreCase(id)) {
                    try {
                        if (info.getVersion() != null) {
                            String v = cleanVersionToken(info.getVersion().toString());
                            if (!v.isEmpty()) {
                                return v;
                            }
                        }
                    } catch (Throwable ignored) {
                        // Try container/file fallback below.
                    }
                }
            }
        }
        if (modListOrNull != null) {
            try {
                Optional<? extends ModContainer> container = modListOrNull.getModContainerById(targetModId);
                if (container != null && container.isPresent() && container.get().getModInfo() != null) {
                    var ver = container.get().getModInfo().getVersion();
                    if (ver != null) {
                        String v = cleanVersionToken(ver.toString());
                        if (!v.isEmpty()) {
                            return v;
                        }
                    }
                }
            } catch (Throwable ignored) {
                // Fall through to mod file info.
            }
            try {
                IModFileInfo fileInfo = modListOrNull.getModFileById(targetModId);
                if (fileInfo != null) {
                    String v = cleanVersionToken(fileInfo.versionString());
                    if (!v.isEmpty()) {
                        return v;
                    }
                }
            } catch (Throwable ignored) {
                // Return empty below.
            }
        }
        return "";
    }

    private static String cleanVersionToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String clean = InstalledModMetadata.sanitizeInline(scrubLocalPaths(raw), 64);
        if (clean.isEmpty() || "unknown".equalsIgnoreCase(clean) || "[redacted]".equals(clean)) {
            return "";
        }
        return clean;
    }

    private static String scrubLocalPaths(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = PATH_OR_JAR_PATTERN.matcher(raw).replaceAll("[redacted]");
        return cleaned.trim();
    }

    private static IConfigurable safeModConfig(IModInfo info) {
        try {
            return info.getConfig();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static IConfigurable safeFileConfig(IModFileInfo owningFile) {
        if (owningFile == null) {
            return null;
        }
        try {
            return owningFile.getConfig();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Optional<Object> readConfigElement(IConfigurable cfg, String key) {
        if (cfg == null || key == null || key.isEmpty()) {
            return Optional.empty();
        }
        try {
            Optional<Object> val = cfg.getConfigElement(key);
            return val == null ? Optional.empty() : val;
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    private static String safeString(Supplier<String> supplier) {
        try {
            String value = supplier.get();
            return value == null ? "" : value;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private record UrlBundle(
            String homepageUrl,
            String docsUrl,
            String issueTrackerUrl,
            List<String> extraUrls) {}

    private record CapturedBundle(
            int rawModCount,
            String minecraftVersion,
            String neoforgeVersion,
            List<InstalledModMetadata> mods) {}

    private record CachedCapture(
            WeakReference<ModList> modListRef,
            int rawModCount,
            String minecraftVersion,
            String neoforgeVersion,
            List<InstalledModMetadata> mods) {

        boolean matches(ModList current) {
            if (current == null || modListRef.get() != current) {
                return false;
            }
            try {
                List<IModInfo> currentMods = current.getMods();
                return currentMods != null && currentMods.size() == rawModCount;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }
}
