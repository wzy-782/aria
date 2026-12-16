package com.aria.companion.tools;

import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeLookupPort;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure-Java Team F lookup descriptor builder implementing {@link ExternalKnowledgeLookupPort}.
 *
 * <p>Emits only privacy-scrubbed public identifiers, mod metadata, untrusted {@code http}/{@code https}
 * reference URLs ({@code urlsUntrusted=true}), and public tags. Actively strips player UUIDs,
 * player entity names, world seeds, coordinates, save paths, credentials, and raw NBT payloads.
 */
public final class DefaultExternalKnowledgeLookupService implements ExternalKnowledgeLookupPort {
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");
    private static final Pattern PATH_PATTERN = Pattern.compile(
            "(?i)(?:file://\\S*|jar:\\S*|[a-z]:[\\\\/]\\S+|/(?:home|users|root|tmp|var|opt|etc|mnt|srv)/\\S*|\\S+\\.jar(?:!/\\S*)?|\\bsaves[/\\\\]\\S+)");
    private static final Pattern SECRET_PATTERN = Pattern.compile(
            "(?i)(?:\\bsk-[a-z0-9_-]{8,}|\\bAIza[a-z0-9_-]{10,}|\\bghp_[a-z0-9]{10,}|\\bxox[a-z]-[a-z0-9-]{8,}|\\bbearer\\s+\\S+|\\b(?:api[_-]?key|token|secret|password|authorization)\\s*[:=]\\s*\\S+)");
    private static final Pattern COORD_PATTERN = Pattern.compile(
            "(?i)\\bx\\s*[:=]\\s*-?\\d+(?:\\.\\d+)?\\s*,?\\s*y\\s*[:=]\\s*-?\\d+(?:\\.\\d+)?\\s*,?\\s*z\\s*[:=]\\s*-?\\d+(?:\\.\\d+)?\\b");
    private static final Pattern SEED_PATTERN = Pattern.compile(
            "(?i)\\b(?:world[_-]?seed|seed)\\s*[:=]\\s*-?\\d+\\b");
    private static final Pattern RAW_NBT_MARKERS = Pattern.compile(
            "(?:\\bid\\s*:|\\bCount\\s*:|\\btag\\s*:|\\bForgeData\\s*:|\\bNeoForgeData\\s*:|\\bcomponents\\s*:)");

    private final InstalledModCatalogService catalogService;

    public DefaultExternalKnowledgeLookupService() {
        this(null);
    }

    public DefaultExternalKnowledgeLookupService(InstalledModCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @Override
    public Optional<ExternalKnowledgeLookupDescriptor> buildDescriptorForObject(
            PerceivedObjectSnapshot perceivedObject) {
        return buildDescriptorForObject(perceivedObject, "");
    }

    public Optional<ExternalKnowledgeLookupDescriptor> buildDescriptorForObject(
            PerceivedObjectSnapshot perceivedObject, String lookupHint) {
        if (perceivedObject == null || !perceivedObject.isValidTarget()) {
            return Optional.empty();
        }
        ModOwnershipResolution resolvedOwner = enrichOwnership(perceivedObject);
        String safeDisplayName = sanitizeObjectDisplayName(perceivedObject);
        String safeTranslationKey = scrubSensitiveText(perceivedObject.translationKey(), 160);
        String safeRegistryId = scrubSensitiveText(perceivedObject.registryId(), 160);
        String safeNamespace = scrubSensitiveText(perceivedObject.namespace(), 80);
        String safeLookupHint = scrubSensitiveText(lookupHint, 120);

        List<String> safeTags = sanitizePublicTags(perceivedObject.tags());
        List<String> safeUrls = filterSafePublicUrls(resolvedOwner.declaredUrls());

        ExternalKnowledgeLookupDescriptor descriptor = new ExternalKnowledgeLookupDescriptor(
                perceivedObject.objectKind().name(),
                safeRegistryId,
                safeNamespace,
                safeDisplayName,
                safeTranslationKey,
                resolvedOwner.modId(),
                scrubSensitiveText(resolvedOwner.modName(), 120),
                resolvedOwner.modVersion(),
                resolvedOwner.minecraftVersion(),
                resolvedOwner.loader(),
                safeUrls,
                resolvedOwner.confidence().name(),
                safeTags,
                safeLookupHint,
                true);
        return Optional.of(descriptor);
    }

    @Override
    public Optional<ExternalKnowledgeLookupDescriptor> buildDescriptorForMod(InstalledModMetadata mod) {
        return buildDescriptorForMod(mod, "");
    }

    public Optional<ExternalKnowledgeLookupDescriptor> buildDescriptorForMod(
            InstalledModMetadata mod, String lookupHint) {
        if (mod == null || mod.modId().isBlank()) {
            return Optional.empty();
        }
        String primaryNamespace = mod.declaredNamespaces().isEmpty()
                ? mod.modId()
                : mod.declaredNamespaces().get(0);
        String confidence = mod.metadataPresent()
                ? OwnershipConfidence.CONFIRMED.name()
                : OwnershipConfidence.INFERRED.name();
        String displayName = mod.displayName().isEmpty()
                ? mod.modId()
                : scrubSensitiveText(mod.displayName(), 120);

        ExternalKnowledgeLookupDescriptor descriptor = new ExternalKnowledgeLookupDescriptor(
                PerceivedObjectKind.MOD.name(),
                mod.modId(),
                primaryNamespace,
                displayName,
                "",
                mod.modId(),
                displayName,
                mod.version(),
                mod.minecraftVersion(),
                mod.loader(),
                filterSafePublicUrls(mod.declaredUrls()),
                confidence,
                List.of(),
                scrubSensitiveText(lookupHint, 120),
                true);
        return Optional.of(descriptor);
    }

    @Override
    public List<ExternalKnowledgeLookupDescriptor> buildLookupDescriptorsForBundle(
            List<PerceivedObjectSnapshot> perceivedObjects, String lookupHint, int maxDescriptors) {
        if (perceivedObjects == null || perceivedObjects.isEmpty() || maxDescriptors <= 0) {
            return List.of();
        }
        int cap = Math.min(maxDescriptors, KnowledgeEvidenceBundle.MAX_EXTERNAL_LOOKUPS);
        String safeHint = scrubSensitiveText(lookupHint, 120);
        List<ExternalKnowledgeLookupDescriptor> out = new ArrayList<>(cap);
        Set<String> seenKeys = new LinkedHashSet<>();
        for (PerceivedObjectSnapshot obj : perceivedObjects) {
            if (out.size() >= cap) {
                break;
            }
            if (obj == null || !obj.isValidTarget()) {
                continue;
            }
            String dedupKey = obj.objectKind().name() + "|" + obj.registryId();
            if (!seenKeys.add(dedupKey)) {
                continue;
            }
            buildDescriptorForObject(obj, safeHint).ifPresent(out::add);
        }
        return List.copyOf(out);
    }

    private ModOwnershipResolution enrichOwnership(PerceivedObjectSnapshot perceived) {
        ModOwnershipResolution owner = perceived.ownership();
        if (catalogService == null || !catalogService.isReady()) {
            return owner;
        }
        if (owner.confidence() == OwnershipConfidence.UNKNOWN && !perceived.registryId().isEmpty()) {
            return catalogService.resolveOwnership(perceived.registryId(), null);
        }
        if (owner.confidence() == OwnershipConfidence.CONFIRMED && !owner.modId().isEmpty()) {
            Optional<InstalledModMetadata> installed = catalogService.findInstalledMod(owner.modId());
            if (installed.isPresent() && installed.get().metadataPresent()) {
                InstalledModMetadata mod = installed.get();
                List<String> urls = owner.declaredUrls().isEmpty() ? mod.declaredUrls() : owner.declaredUrls();
                String name = owner.modName().isEmpty() ? mod.displayName() : owner.modName();
                String ver = owner.modVersion().isEmpty() ? mod.version() : owner.modVersion();
                String mc = owner.minecraftVersion().isEmpty() ? mod.minecraftVersion() : owner.minecraftVersion();
                String loader = owner.loader().isEmpty() ? mod.loader() : owner.loader();
                return new ModOwnershipResolution(
                        owner.modId(),
                        name,
                        ver,
                        mc,
                        loader,
                        urls,
                        OwnershipConfidence.CONFIRMED,
                        owner.candidateModIds(),
                        owner.reason());
            }
        }
        return owner;
    }

    private static String sanitizeObjectDisplayName(PerceivedObjectSnapshot perceived) {
        if (perceived.objectKind() == PerceivedObjectKind.ENTITY
                && "minecraft:player".equals(perceived.registryId())) {
            // Never expose another player's username in external lookup descriptors.
            return "Player";
        }
        return scrubSensitiveText(perceived.displayName(), 160);
    }

    static List<String> filterSafePublicUrls(List<String> rawUrls) {
        if (rawUrls == null || rawUrls.isEmpty()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String raw : rawUrls) {
            if (out.size() >= 6) {
                break;
            }
            String safe = sanitizeStrictPublicUrl(raw);
            if (!safe.isEmpty()) {
                out.add(safe);
            }
        }
        return List.copyOf(out);
    }

    static String sanitizeStrictPublicUrl(String rawUrl) {
        String pre = InstalledModMetadata.sanitizePublicHttpUrl(rawUrl);
        if (pre.isEmpty()) {
            return "";
        }
        String lower = pre.toLowerCase(Locale.ROOT);
        if (lower.contains(".jar")
                || lower.contains("!/")
                || lower.contains("\\")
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
            URI uri = URI.create(pre);
            String host = uri.getHost();
            int port = uri.getPort();
            if (host == null
                    || host.isBlank()
                    || host.contains("@")
                    || uri.getRawUserInfo() != null
                    || (port != -1 && (port < 1 || port > 65535))) {
                return "";
            }
            return uri.toASCIIString();
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }

    static List<String> sanitizePublicTags(List<String> rawTags) {
        if (rawTags == null || rawTags.isEmpty()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String tag : rawTags) {
            if (out.size() >= 16) {
                break;
            }
            String norm = ItemIdentity.normalizeTagId(tag);
            if (!norm.isEmpty()
                    && norm.length() <= 128
                    && !UUID_PATTERN.matcher(norm).find()
                    && !PATH_PATTERN.matcher(norm).find()
                    && !SECRET_PATTERN.matcher(norm).find()) {
                out.add(norm);
            }
        }
        return List.copyOf(out);
    }

    static String scrubSensitiveText(String raw, int maxLen) {
        if (raw == null || raw.isBlank() || maxLen <= 0) {
            return "";
        }
        String clean = InstalledModMetadata.sanitizeInline(raw, Math.max(maxLen, 256));
        if (clean.isEmpty()) {
            return "";
        }
        clean = UUID_PATTERN.matcher(clean).replaceAll("[redacted]");
        clean = PATH_PATTERN.matcher(clean).replaceAll("[redacted]");
        clean = SECRET_PATTERN.matcher(clean).replaceAll("[redacted]");
        clean = COORD_PATTERN.matcher(clean).replaceAll("[redacted]");
        clean = SEED_PATTERN.matcher(clean).replaceAll("[redacted]");
        clean = scrubRawSnbtBlocks(clean);
        return InstalledModMetadata.sanitizeInline(clean, maxLen);
    }

    private static String scrubRawSnbtBlocks(String input) {
        if (input.indexOf('{') < 0) {
            return input;
        }
        StringBuilder sb = new StringBuilder(input.length());
        int i = 0;
        int len = input.length();
        while (i < len) {
            char ch = input.charAt(i);
            if (ch == '{') {
                int end = findMatchingBrace(input, i);
                if (end > i) {
                    String candidate = input.substring(i, end + 1);
                    if (RAW_NBT_MARKERS.matcher(candidate).find()) {
                        sb.append("[redacted]");
                        i = end + 1;
                        continue;
                    }
                } else {
                    String tail = input.substring(i);
                    if (RAW_NBT_MARKERS.matcher(tail).find()) {
                        sb.append("[redacted]");
                        break;
                    }
                }
            }
            sb.append(ch);
            i++;
        }
        return sb.toString();
    }

    private static int findMatchingBrace(String text, int openIndex) {
        int depth = 0;
        boolean inQuotes = false;
        char quoteChar = 0;
        for (int i = openIndex; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '\\' && i + 1 < text.length()) {
                    i++;
                    continue;
                }
                if (c == quoteChar) {
                    inQuotes = false;
                }
                continue;
            }
            if (c == '"' || c == '\'') {
                inQuotes = true;
                quoteChar = c;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }
}
