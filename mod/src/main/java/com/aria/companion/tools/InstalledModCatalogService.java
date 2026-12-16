package com.aria.companion.tools;

import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.OwnershipConfidence;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Pure-Java installed mod catalog, namespace index, search service, and generic ownership
 * attribution engine.
 *
 * <p>Never hardcodes mod lists and never assumes {@code namespace == owningModId}. Distinguishes
 * confirmed ModList ownership, multi-mod shared namespaces, class/module hint disambiguation, and
 * unconfirmed namespace inference.
 */
public final class InstalledModCatalogService {
    private static final int HARD_MAX_SEARCH_RESULTS = 32;
    private static final Pattern VALID_NAMESPACE_PATTERN = Pattern.compile("^[a-z0-9_.-]+$");
    private static final Pattern HINT_SPLIT_PATTERN = Pattern.compile("[./$]+");

    private static final Set<String> SHARED_CONVENTION_NAMESPACES = Set.of("c");

    private static final Set<String> GENERIC_PACKAGE_SEGMENTS = Set.of(
            "com", "net", "org", "io", "dev", "me", "java", "javax",
            "common", "client", "server", "api", "core", "util", "utils", "impl",
            "block", "blocks", "item", "items", "entity", "entities", "world", "level",
            "content", "registry", "data", "mod", "mods", "neoforge", "forge", "fabric",
            "init", "config", "network", "recipe", "recipes", "compat", "integration");

    private final AtomicReference<CatalogSnapshot> snapshotRef =
            new AtomicReference<>(CatalogSnapshot.empty("not_initialized"));

    public InstalledModCatalogService() {}

    public InstalledModCatalogService(List<InstalledModMetadata> initialMods) {
        updateFromMods(initialMods);
    }

    public void updateFromMods(List<InstalledModMetadata> mods) {
        if (mods == null || mods.isEmpty()) {
            snapshotRef.set(CatalogSnapshot.empty("no_installed_mods_captured"));
            return;
        }
        snapshotRef.set(buildSnapshot(mods));
    }

    public void invalidate(String reason) {
        String safe = (reason == null || reason.isBlank()) ? "invalidated" : reason.trim();
        snapshotRef.set(CatalogSnapshot.empty(safe));
    }

    public List<InstalledModMetadata> listInstalledMods() {
        return snapshotRef.get().orderedMods;
    }

    public Optional<InstalledModMetadata> findInstalledMod(String modId) {
        String norm = KnowledgeTextNormalizer.normalizeId(modId);
        if (norm.isEmpty()) {
            return Optional.empty();
        }
        return Optional.ofNullable(snapshotRef.get().modsById.get(norm));
    }

    public List<InstalledModMetadata> findModsByNamespace(String namespaceOrRegistryId) {
        String ns = extractNamespaceToken(namespaceOrRegistryId);
        if (ns.isEmpty()) {
            return List.of();
        }
        return snapshotRef.get().modsByNamespace.getOrDefault(ns, List.of());
    }

    public int modCount() {
        return snapshotRef.get().orderedMods.size();
    }

    public boolean isReady() {
        return !snapshotRef.get().orderedMods.isEmpty();
    }

    public String statusReason() {
        return snapshotRef.get().statusReason;
    }

    /**
     * Searches installed mods by mod ID, display name, description, declared namespaces, authors,
     * and module name (supporting EN + CJK + snake_case/camelCase tokens).
     */
    public List<InstalledModMetadata> searchMods(String query, int maxResults) {
        CatalogSnapshot snap = snapshotRef.get();
        if (snap.orderedMods.isEmpty() || query == null || query.isBlank()) {
            return List.of();
        }
        int cap = clampCap(maxResults, HARD_MAX_SEARCH_RESULTS);
        if (cap == 0) {
            return List.of();
        }
        String qRaw = KnowledgeTextNormalizer.sanitizeSingleLine(query, 160).toLowerCase(Locale.ROOT);
        String qNorm = KnowledgeTextNormalizer.normalizeLookup(qRaw);
        List<String> qTokens = KnowledgeTextNormalizer.queryTokens(qRaw);

        Set<String> candidateModIds = new LinkedHashSet<>();
        InstalledModMetadata directId = snap.modsById.get(qRaw);
        if (directId != null) {
            candidateModIds.add(directId.modId());
        }
        for (InstalledModMetadata nsMatch : snap.modsByNamespace.getOrDefault(qRaw, List.of())) {
            candidateModIds.add(nsMatch.modId());
        }
        for (String token : qTokens) {
            Set<String> hits = snap.tokenToModIds.get(token);
            if (hits != null) {
                candidateModIds.addAll(hits);
            }
        }
        if (candidateModIds.isEmpty()) {
            for (InstalledModMetadata mod : snap.orderedMods) {
                candidateModIds.add(mod.modId());
            }
        }

        List<ScoredMod> scored = new ArrayList<>();
        for (String id : candidateModIds) {
            InstalledModMetadata mod = snap.modsById.get(id);
            if (mod == null) {
                continue;
            }
            int score = scoreModMatch(qRaw, qNorm, qTokens, mod);
            if (score > 0) {
                scored.add(new ScoredMod(mod, score));
            }
        }
        scored.sort((a, b) -> {
            int cmp = Integer.compare(b.score(), a.score());
            if (cmp != 0) {
                return cmp;
            }
            return a.mod().modId().compareTo(b.mod().modId());
        });

        int limit = Math.min(cap, scored.size());
        List<InstalledModMetadata> out = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            out.add(scored.get(i).mod());
        }
        return List.copyOf(out);
    }

    public ModOwnershipResolution resolveOwnership(String registryNamespaceOrId) {
        return resolveOwnership(registryNamespaceOrId, null);
    }

    /**
     * Resolves ownership for a registry ID (e.g. {@code mod:item}) or bare namespace without
     * hardcoding mod lists or assuming {@code namespace == modId}.
     */
    public ModOwnershipResolution resolveOwnership(
            String registryNamespaceOrId, String optionalClassOrModuleHint) {
        if (registryNamespaceOrId == null || registryNamespaceOrId.isBlank()) {
            return ModOwnershipResolution.unknown("blank_registry_id_or_namespace");
        }
        String sanitized = InstalledModMetadata.sanitizeToken(registryNamespaceOrId, 160)
                .toLowerCase(Locale.ROOT);
        if (sanitized.startsWith("#")) {
            sanitized = sanitized.substring(1).trim();
        }
        if (sanitized.isEmpty()) {
            return ModOwnershipResolution.unknown("blank_registry_id_or_namespace");
        }

        int colon = sanitized.indexOf(':');
        String namespace;
        boolean hasExplicitPath = false;
        if (colon == 0) {
            return ModOwnershipResolution.unknown("empty_namespace");
        } else if (colon > 0) {
            namespace = sanitized.substring(0, colon);
            String path = sanitized.substring(colon + 1);
            if (path.isEmpty() || !VALID_NAMESPACE_PATTERN.matcher(namespace).matches()) {
                return ModOwnershipResolution.unknown("invalid_registry_id_syntax");
            }
            hasExplicitPath = true;
        } else {
            namespace = sanitized;
            if (!VALID_NAMESPACE_PATTERN.matcher(namespace).matches()) {
                return ModOwnershipResolution.unknown("invalid_namespace_syntax");
            }
        }

        if ("unknown".equals(namespace) || "none".equals(namespace) || "null".equals(namespace)) {
            return ModOwnershipResolution.unknown("placeholder_namespace:" + namespace);
        }

        CatalogSnapshot snap = snapshotRef.get();
        List<InstalledModMetadata> namespaceMatches = snap.modsByNamespace.getOrDefault(namespace, List.of());
        List<InstalledModMetadata> hintMatches = matchModuleOrClassHint(snap, optionalClassOrModuleHint);

        // 1. Disambiguate or resolve via explicit non-vanilla class/module hint when available.
        if (!hintMatches.isEmpty()) {
            List<InstalledModMetadata> narrowedByNamespace = intersectMods(namespaceMatches, hintMatches);
            if (narrowedByNamespace.size() == 1) {
                return resolveMatchedSingleMod(narrowedByNamespace.get(0), "matched_module_hint");
            }
            if (narrowedByNamespace.size() > 1) {
                return ModOwnershipResolution.ambiguous(
                        extractModIds(narrowedByNamespace),
                        "ambiguous_module_hint_in_namespace:" + namespace);
            }

            // Even if the block/item is registered under "minecraft", a shared namespace, or a
            // third-party convention namespace, a unique non-vanilla module match wins; however,
            // never let a vanilla Block/Item class ("minecraft") steal ownership of a non-vanilla
            // or shared namespace.
            if (hintMatches.size() == 1) {
                InstalledModMetadata hintMod = hintMatches.get(0);
                boolean hintIsVanillaOnly = "minecraft".equals(hintMod.modId());
                if (!hintIsVanillaOnly || "minecraft".equals(namespace)) {
                    return resolveMatchedSingleMod(hintMod, "matched_module_hint");
                }
            } else if (namespaceMatches.isEmpty() || SHARED_CONVENTION_NAMESPACES.contains(namespace)) {
                List<InstalledModMetadata> nonVanillaHints = new ArrayList<>();
                for (InstalledModMetadata hm : hintMatches) {
                    if (!"minecraft".equals(hm.modId())) {
                        nonVanillaHints.add(hm);
                    }
                }
                if (nonVanillaHints.size() == 1) {
                    return resolveMatchedSingleMod(nonVanillaHints.get(0), "matched_module_hint");
                }
                if (!nonVanillaHints.isEmpty()) {
                    return ModOwnershipResolution.ambiguous(
                            extractModIds(nonVanillaHints),
                            "ambiguous_module_hint_for_namespace:" + namespace);
                }
            }
        }

        // 2. Resolve via declared namespace index.
        if (namespaceMatches.size() == 1) {
            return resolveMatchedSingleMod(namespaceMatches.get(0), "matched_declared_namespace");
        }
        if (namespaceMatches.size() > 1) {
            return ModOwnershipResolution.ambiguous(
                    extractModIds(namespaceMatches),
                    "multiple_mods_share_namespace:" + namespace);
        }

        // 3. Shared convention namespace ("c") with no unique hint must stay AMBIGUOUS, never inferred as a mod "c".
        if (SHARED_CONVENTION_NAMESPACES.contains(namespace)) {
            return ModOwnershipResolution.ambiguous(
                    List.of(),
                    "shared_common_namespace:" + namespace);
        }

        // 4. Uninstalled / unconfirmed namespace: never fabricate CONFIRMED without confirmed mod metadata.
        if (hasExplicitPath) {
            String reason = snap.orderedMods.isEmpty()
                    ? "namespace_inferred_without_mod_metadata"
                    : "namespace_inferred_not_in_installed_catalog";
            return ModOwnershipResolution.inferred(
                    namespace,
                    humanizeNamespace(namespace),
                    snap.knownMinecraftVersion,
                    "",
                    reason);
        }

        return ModOwnershipResolution.unknown(
                snap.orderedMods.isEmpty()
                        ? "mod_catalog_unavailable:" + namespace
                        : "uninstalled_or_unknown_namespace:" + namespace);
    }

    private static ModOwnershipResolution resolveMatchedSingleMod(
            InstalledModMetadata mod, String confirmedReason) {
        if (!mod.metadataPresent()) {
            return ModOwnershipResolution.inferred(
                    mod.modId(),
                    mod.displayName(),
                    mod.minecraftVersion(),
                    mod.loader(),
                    "unconfirmed_mod_metadata");
        }
        return ModOwnershipResolution.confirmed(mod, confirmedReason);
    }

    private static List<InstalledModMetadata> matchModuleOrClassHint(
            CatalogSnapshot snap, String optionalClassOrModuleHint) {
        if (optionalClassOrModuleHint == null || optionalClassOrModuleHint.isBlank() || snap.orderedMods.isEmpty()) {
            return List.of();
        }
        String hint = InstalledModMetadata.sanitizeInline(optionalClassOrModuleHint, 240)
                .toLowerCase(Locale.ROOT);
        if (hint.startsWith("module:")) {
            hint = hint.substring("module:".length()).trim();
        } else if (hint.startsWith("mod:")) {
            hint = hint.substring("mod:".length()).trim();
        }
        if (hint.isEmpty()) {
            return List.of();
        }

        // Exact match on moduleName first (or modId when moduleName is absent/equal).
        List<InstalledModMetadata> exactModuleMatches = snap.modsByModuleName.getOrDefault(hint, List.of());
        if (!exactModuleMatches.isEmpty()) {
            return exactModuleMatches;
        }
        InstalledModMetadata exactIdMod = snap.modsById.get(hint);
        if (exactIdMod != null) {
            return List.of(exactIdMod);
        }

        // Parse Java FQCN / package / module path segments.
        String[] rawSegments = HINT_SPLIT_PATTERN.split(hint);
        List<String> candidateSegments = new ArrayList<>();
        for (String seg : rawSegments) {
            String clean = seg.trim();
            if (clean.length() >= 2 && !GENERIC_PACKAGE_SEGMENTS.contains(clean)) {
                candidateSegments.add(clean);
            }
        }
        if (candidateSegments.isEmpty()) {
            return List.of();
        }

        LinkedHashMap<String, InstalledModMetadata> matchedByModule = new LinkedHashMap<>();
        for (String seg : candidateSegments) {
            for (InstalledModMetadata m : snap.modsByModuleName.getOrDefault(seg, List.of())) {
                matchedByModule.put(m.modId(), m);
            }
            String compactSeg = stripDelimiters(seg);
            if (compactSeg.length() >= 3) {
                for (InstalledModMetadata m : snap.modsByCompactModuleName.getOrDefault(compactSeg, List.of())) {
                    matchedByModule.put(m.modId(), m);
                }
            }
        }
        if (!matchedByModule.isEmpty()) {
            return List.copyOf(matchedByModule.values());
        }

        LinkedHashMap<String, InstalledModMetadata> matchedById = new LinkedHashMap<>();
        for (String seg : candidateSegments) {
            InstalledModMetadata m = snap.modsById.get(seg);
            if (m != null) {
                matchedById.put(m.modId(), m);
                continue;
            }
            String compactSeg = stripDelimiters(seg);
            if (compactSeg.length() >= 3) {
                for (InstalledModMetadata byCompact : snap.modsByCompactId.getOrDefault(compactSeg, List.of())) {
                    matchedById.put(byCompact.modId(), byCompact);
                }
            }
        }
        return matchedById.isEmpty() ? List.of() : List.copyOf(matchedById.values());
    }

    private static List<InstalledModMetadata> intersectMods(
            List<InstalledModMetadata> a, List<InstalledModMetadata> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return List.of();
        }
        Set<String> bIds = new LinkedHashSet<>(b.size());
        for (InstalledModMetadata m : b) {
            bIds.add(m.modId());
        }
        List<InstalledModMetadata> out = new ArrayList<>();
        for (InstalledModMetadata m : a) {
            if (bIds.contains(m.modId())) {
                out.add(m);
            }
        }
        return out;
    }

    private static List<String> extractModIds(List<InstalledModMetadata> mods) {
        List<String> ids = new ArrayList<>(mods.size());
        for (InstalledModMetadata m : mods) {
            if (!m.modId().isEmpty()) {
                ids.add(m.modId());
            }
        }
        return List.copyOf(ids);
    }

    private static CatalogSnapshot buildSnapshot(List<InstalledModMetadata> rawMods) {
        Map<String, InstalledModMetadata> modsById = new LinkedHashMap<>();
        for (InstalledModMetadata mod : rawMods) {
            if (mod == null || mod.modId().isEmpty()) {
                continue;
            }
            InstalledModMetadata prev = modsById.get(mod.modId());
            if (prev == null || (!prev.metadataPresent() && mod.metadataPresent())) {
                modsById.put(mod.modId(), mod);
            }
        }
        if (modsById.isEmpty()) {
            return CatalogSnapshot.empty("no_valid_mods");
        }

        List<InstalledModMetadata> ordered = new ArrayList<>(modsById.values());
        ordered.sort(Comparator.comparing(InstalledModMetadata::modId));

        Map<String, List<InstalledModMetadata>> byNamespace = new HashMap<>();
        Map<String, List<InstalledModMetadata>> byModule = new HashMap<>();
        Map<String, List<InstalledModMetadata>> byCompactModule = new HashMap<>();
        Map<String, List<InstalledModMetadata>> byCompactId = new HashMap<>();
        Map<String, Set<String>> tokenIndex = new HashMap<>();
        String knownMcVersion = "";

        for (InstalledModMetadata mod : ordered) {
            if (knownMcVersion.isEmpty() && !mod.minecraftVersion().isEmpty() && mod.metadataPresent()) {
                knownMcVersion = mod.minecraftVersion();
            }
            for (String ns : mod.declaredNamespaces()) {
                if (!ns.isEmpty()) {
                    byNamespace.computeIfAbsent(ns, ignored -> new ArrayList<>()).add(mod);
                    indexModTokens(ns, mod.modId(), tokenIndex);
                }
            }
            if (!mod.moduleName().isEmpty()) {
                String modModule = mod.moduleName().toLowerCase(Locale.ROOT);
                byModule.computeIfAbsent(modModule, ignored -> new ArrayList<>()).add(mod);
                String compactMod = stripDelimiters(modModule);
                if (!compactMod.isEmpty()) {
                    byCompactModule.computeIfAbsent(compactMod, ignored -> new ArrayList<>()).add(mod);
                }
                indexModTokens(modModule, mod.modId(), tokenIndex);
            }
            String compactId = stripDelimiters(mod.modId());
            if (!compactId.isEmpty()) {
                byCompactId.computeIfAbsent(compactId, ignored -> new ArrayList<>()).add(mod);
            }
            indexModTokens(mod.modId(), mod.modId(), tokenIndex);
            indexModTokens(mod.displayName(), mod.modId(), tokenIndex);
            indexModTokens(mod.description(), mod.modId(), tokenIndex);
            for (String author : mod.authors()) {
                indexModTokens(author, mod.modId(), tokenIndex);
            }
        }

        return new CatalogSnapshot(
                "ready",
                knownMcVersion,
                List.copyOf(ordered),
                Map.copyOf(modsById),
                freezeListMap(byNamespace),
                freezeListMap(byModule),
                freezeListMap(byCompactModule),
                freezeListMap(byCompactId),
                freezeSetMap(tokenIndex));
    }

    private static void indexModTokens(String text, String modId, Map<String, Set<String>> tokenIndex) {
        for (String token : KnowledgeTextNormalizer.indexTokens(text)) {
            if (!token.isEmpty()) {
                tokenIndex.computeIfAbsent(token, ignored -> new LinkedHashSet<>()).add(modId);
            }
        }
    }

    private static int scoreModMatch(
            String qRaw, String qNorm, List<String> qTokens, InstalledModMetadata mod) {
        String id = mod.modId();
        String name = KnowledgeTextNormalizer.sanitizeSingleLine(mod.displayName(), 120).toLowerCase(Locale.ROOT);
        String nameNorm = KnowledgeTextNormalizer.normalizeLookup(name);
        String descNorm = KnowledgeTextNormalizer.normalizeLookup(mod.description());
        String moduleLow = mod.moduleName().toLowerCase(Locale.ROOT);

        if (id.equals(qRaw)) {
            return 1000;
        }
        if (mod.declaredNamespaces().contains(qRaw)) {
            return 940;
        }
        if ((!name.isEmpty() && name.equals(qRaw)) || (!nameNorm.isEmpty() && nameNorm.equals(qNorm))) {
            return 920;
        }
        if (!moduleLow.isEmpty() && moduleLow.equals(qRaw)) {
            return 880;
        }
        if (!name.isEmpty() && name.startsWith(qRaw)) {
            return 780;
        }
        if ((!name.isEmpty() && name.contains(qRaw))
                || (!nameNorm.isEmpty() && !qNorm.isEmpty() && nameNorm.contains(qNorm))) {
            return 700;
        }
        if (id.contains(qRaw) || (!qNorm.isEmpty() && KnowledgeTextNormalizer.normalizeLookup(id).contains(qNorm))) {
            return 640;
        }
        for (String ns : mod.declaredNamespaces()) {
            if (ns.contains(qRaw)) {
                return 600;
            }
        }
        if (!descNorm.isEmpty() && !qNorm.isEmpty() && descNorm.contains(qNorm)) {
            return 480;
        }
        for (String author : mod.authors()) {
            String authLow = author.toLowerCase(Locale.ROOT);
            if (authLow.equals(qRaw) || authLow.contains(qRaw)) {
                return 440;
            }
        }
        if (!qTokens.isEmpty()) {
            StringBuilder combined = new StringBuilder(id).append(' ').append(nameNorm).append(' ').append(descNorm);
            for (String ns : mod.declaredNamespaces()) {
                combined.append(' ').append(ns);
            }
            for (String author : mod.authors()) {
                combined.append(' ').append(KnowledgeTextNormalizer.normalizeLookup(author));
            }
            String haystack = combined.toString();
            int hits = 0;
            for (String tok : qTokens) {
                if (haystack.contains(tok)) {
                    hits++;
                }
            }
            if (hits == qTokens.size()) {
                return 520;
            }
            if (hits > 0 && hits * 2 >= qTokens.size()) {
                return 300 + hits;
            }
        }
        return 0;
    }

    private static String extractNamespaceToken(String namespaceOrRegistryId) {
        if (namespaceOrRegistryId == null || namespaceOrRegistryId.isBlank()) {
            return "";
        }
        String clean = InstalledModMetadata.sanitizeToken(namespaceOrRegistryId, 160).toLowerCase(Locale.ROOT);
        if (clean.startsWith("#")) {
            clean = clean.substring(1).trim();
        }
        int colon = clean.indexOf(':');
        return colon > 0 ? clean.substring(0, colon) : clean;
    }

    private static String humanizeNamespace(String ns) {
        if (ns == null || ns.isBlank()) {
            return "";
        }
        String[] parts = ns.split("[_.-]+");
        List<String> words = new ArrayList<>();
        for (String part : parts) {
            if (!part.isEmpty()) {
                words.add(Character.toUpperCase(part.charAt(0)) + part.substring(1));
            }
        }
        return words.isEmpty() ? ns : String.join(" ", words);
    }

    private static String stripDelimiters(String token) {
        if (token == null || token.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(token.length());
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int clampCap(int requested, int hardMax) {
        if (requested <= 0) {
            return 0;
        }
        return Math.min(requested, hardMax);
    }

    private static <T> Map<String, List<T>> freezeListMap(Map<String, List<T>> raw) {
        Map<String, List<T>> out = new HashMap<>(raw.size());
        for (Map.Entry<String, List<T>> entry : raw.entrySet()) {
            out.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, Set<String>> freezeSetMap(Map<String, Set<String>> raw) {
        Map<String, Set<String>> out = new HashMap<>(raw.size());
        for (Map.Entry<String, Set<String>> entry : raw.entrySet()) {
            out.put(entry.getKey(), Set.copyOf(entry.getValue()));
        }
        return Collections.unmodifiableMap(out);
    }

    private record ScoredMod(InstalledModMetadata mod, int score) {}

    private static final class CatalogSnapshot {
        final String statusReason;
        final String knownMinecraftVersion;
        final List<InstalledModMetadata> orderedMods;
        final Map<String, InstalledModMetadata> modsById;
        final Map<String, List<InstalledModMetadata>> modsByNamespace;
        final Map<String, List<InstalledModMetadata>> modsByModuleName;
        final Map<String, List<InstalledModMetadata>> modsByCompactModuleName;
        final Map<String, List<InstalledModMetadata>> modsByCompactId;
        final Map<String, Set<String>> tokenToModIds;

        private CatalogSnapshot(
                String statusReason,
                String knownMinecraftVersion,
                List<InstalledModMetadata> orderedMods,
                Map<String, InstalledModMetadata> modsById,
                Map<String, List<InstalledModMetadata>> modsByNamespace,
                Map<String, List<InstalledModMetadata>> modsByModuleName,
                Map<String, List<InstalledModMetadata>> modsByCompactModuleName,
                Map<String, List<InstalledModMetadata>> modsByCompactId,
                Map<String, Set<String>> tokenToModIds) {
            this.statusReason = statusReason;
            this.knownMinecraftVersion = knownMinecraftVersion;
            this.orderedMods = orderedMods;
            this.modsById = modsById;
            this.modsByNamespace = modsByNamespace;
            this.modsByModuleName = modsByModuleName;
            this.modsByCompactModuleName = modsByCompactModuleName;
            this.modsByCompactId = modsByCompactId;
            this.tokenToModIds = tokenToModIds;
        }

        static CatalogSnapshot empty(String reason) {
            return new CatalogSnapshot(
                    reason,
                    "",
                    List.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of());
        }
    }
}
