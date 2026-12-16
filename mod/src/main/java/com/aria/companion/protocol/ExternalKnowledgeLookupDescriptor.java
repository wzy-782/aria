package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Privacy-scrubbed, immutable external knowledge lookup descriptor prepared by Team B for Team F
 * (external documentation / wiki / MCMod lookup).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Contains NO player UUIDs, player names, world seeds, private coordinates, inventory
 *       contents, chat history, save paths, credentials, or raw NBT dumps.</li>
 *   <li>{@link #declaredUrls()} holds untrusted metadata validated only as bare
 *       {@code http}/{@code https} URLs and is never auto-opened by Team B.</li>
 * </ul>
 */
public record ExternalKnowledgeLookupDescriptor(
        String objectType,
        String registryId,
        String namespace,
        String displayName,
        String translationKey,
        String modId,
        String modName,
        String modVersion,
        String minecraftVersion,
        String loader,
        List<String> declaredUrls,
        String ownershipConfidence,
        List<String> publicTags,
        String lookupHint,
        boolean urlsUntrusted) {

    public ExternalKnowledgeLookupDescriptor {
        objectType = normalizeObjectType(objectType);
        registryId = sanitizeNoPathOrSecret(InstalledModMetadata.sanitizeToken(registryId, 160).toLowerCase(Locale.ROOT));
        String parsedNs = "";
        int colon = registryId.indexOf(':');
        if (colon > 0) {
            parsedNs = registryId.substring(0, colon);
        }
        namespace = (namespace == null || namespace.isBlank())
                ? parsedNs
                : InstalledModMetadata.sanitizeToken(namespace, 80).toLowerCase(Locale.ROOT);
        displayName = sanitizeNoPathOrSecret(InstalledModMetadata.sanitizeInline(displayName, 160));
        translationKey = InstalledModMetadata.sanitizeToken(translationKey, 160);
        modId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
        modName = sanitizeNoPathOrSecret(InstalledModMetadata.sanitizeInline(modName, 120));
        modVersion = InstalledModMetadata.sanitizeInline(modVersion, 64);
        minecraftVersion = InstalledModMetadata.sanitizeInline(minecraftVersion, 40);
        loader = InstalledModMetadata.sanitizeInline(loader, 40).toLowerCase(Locale.ROOT);
        declaredUrls = sanitizeUrls(declaredUrls);
        ownershipConfidence = normalizeConfidence(ownershipConfidence);
        publicTags = sanitizeTags(publicTags);
        lookupHint = sanitizeNoPathOrSecret(InstalledModMetadata.sanitizeInline(lookupHint, 120));
        urlsUntrusted = true;
    }

    public ExternalKnowledgeLookupDescriptor(
            String objectType,
            String registryId,
            String namespace,
            String displayName,
            String translationKey,
            String modId,
            String modName,
            String modVersion,
            String minecraftVersion,
            String loader,
            List<String> declaredUrls,
            String ownershipConfidence) {
        this(
                objectType,
                registryId,
                namespace,
                displayName,
                translationKey,
                modId,
                modName,
                modVersion,
                minecraftVersion,
                loader,
                declaredUrls,
                ownershipConfidence,
                List.of(),
                "",
                true);
    }

    public static ExternalKnowledgeLookupDescriptor fromPerceivedObject(
            PerceivedObjectSnapshot perceived, String lookupHint) {
        if (perceived == null) {
            return new ExternalKnowledgeLookupDescriptor(
                    "UNKNOWN", "", "", "", "", "", "", "", "", "", List.of(), OwnershipConfidence.UNKNOWN.name(),
                    List.of(), lookupHint, true);
        }
        ModOwnershipResolution owner = perceived.ownership();
        return new ExternalKnowledgeLookupDescriptor(
                perceived.objectKind().name(),
                perceived.registryId(),
                perceived.namespace(),
                perceived.displayName(),
                perceived.translationKey(),
                owner.modId(),
                owner.modName(),
                owner.modVersion(),
                owner.minecraftVersion(),
                owner.loader(),
                owner.declaredUrls(),
                owner.confidence().name(),
                perceived.tags(),
                lookupHint,
                true);
    }

    private static String normalizeObjectType(String raw) {
        String clean = InstalledModMetadata.sanitizeToken(raw, 32).toUpperCase(Locale.ROOT);
        return switch (clean) {
            case "ITEM", "BLOCK", "ENTITY", "STRUCTURE", "MOD" -> clean;
            default -> "UNKNOWN";
        };
    }

    private static String normalizeConfidence(String raw) {
        String clean = InstalledModMetadata.sanitizeToken(raw, 32).toUpperCase(Locale.ROOT);
        return switch (clean) {
            case "CONFIRMED", "INFERRED", "AMBIGUOUS" -> clean;
            default -> OwnershipConfidence.UNKNOWN.name();
        };
    }

    private static List<String> sanitizeUrls(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String url : raw) {
            if (out.size() >= 6) {
                break;
            }
            String safe = InstalledModMetadata.sanitizePublicHttpUrl(url);
            if (!safe.isEmpty()) {
                out.add(safe);
            }
        }
        return List.copyOf(new ArrayList<>(out));
    }

    private static List<String> sanitizeTags(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String tag : raw) {
            if (out.size() >= 16) {
                break;
            }
            String norm = ItemIdentity.normalizeTagId(tag);
            if (!norm.isEmpty() && norm.length() <= 128) {
                out.add(norm);
            }
        }
        return List.copyOf(new ArrayList<>(out));
    }

    private static String sanitizeNoPathOrSecret(String clean) {
        if (clean == null || clean.isEmpty()) {
            return "";
        }
        String low = clean.toLowerCase(Locale.ROOT);
        if (low.contains("file://")
                || low.contains(":\\users\\")
                || low.contains("/home/")
                || low.contains("/users/")
                || low.contains("sk-")
                || low.contains("bearer ")) {
            return "[redacted]";
        }
        return clean;
    }
}
