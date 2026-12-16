package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Immutable attribution result resolving a registry object or namespace to an owning mod while
 * explicitly separating confirmed ownership from inferred, ambiguous, and unknown ownership.
 */
public record ModOwnershipResolution(
        String modId,
        String modName,
        String modVersion,
        String minecraftVersion,
        String loader,
        List<String> declaredUrls,
        OwnershipConfidence confidence,
        List<String> candidateModIds,
        String reason) {

    public ModOwnershipResolution {
        modId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
        modName = InstalledModMetadata.sanitizeInline(modName, 120);
        modVersion = InstalledModMetadata.sanitizeInline(modVersion, 64);
        minecraftVersion = InstalledModMetadata.sanitizeInline(minecraftVersion, 40);
        loader = InstalledModMetadata.sanitizeInline(loader, 40).toLowerCase(Locale.ROOT);
        declaredUrls = sanitizeUrls(declaredUrls);
        confidence = confidence == null ? OwnershipConfidence.UNKNOWN : confidence;
        candidateModIds = sanitizeCandidates(candidateModIds);
        reason = InstalledModMetadata.sanitizeInline(reason, 120);
    }

    public static ModOwnershipResolution confirmed(InstalledModMetadata mod, String reason) {
        if (mod == null) {
            return unknown("null_confirmed_mod");
        }
        return new ModOwnershipResolution(
                mod.modId(),
                mod.displayName(),
                mod.version(),
                mod.minecraftVersion(),
                mod.loader(),
                mod.declaredUrls(),
                OwnershipConfidence.CONFIRMED,
                mod.modId().isEmpty() ? List.of() : List.of(mod.modId()),
                reason == null || reason.isBlank() ? "matched_installed_mod" : reason);
    }

    public static ModOwnershipResolution inferred(
            String modId, String modName, String minecraftVersion, String loader, String reason) {
        return new ModOwnershipResolution(
                modId,
                modName,
                "",
                minecraftVersion,
                loader,
                List.of(),
                OwnershipConfidence.INFERRED,
                modId == null || modId.isBlank() ? List.of() : List.of(modId),
                reason == null || reason.isBlank() ? "namespace_inferred_without_mod_metadata" : reason);
    }

    public static ModOwnershipResolution ambiguous(List<String> candidates, String reason) {
        return new ModOwnershipResolution(
                "",
                "",
                "",
                "",
                "",
                List.of(),
                OwnershipConfidence.AMBIGUOUS,
                candidates,
                reason == null || reason.isBlank() ? "multiple_candidate_mods" : reason);
    }

    public static ModOwnershipResolution unknown(String reason) {
        return new ModOwnershipResolution(
                "",
                "",
                "",
                "",
                "",
                List.of(),
                OwnershipConfidence.UNKNOWN,
                List.of(),
                reason == null || reason.isBlank() ? "ownership_unknown" : reason);
    }

    private static List<String> sanitizeUrls(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        for (String url : raw) {
            if (urls.size() >= 6) {
                break;
            }
            String safe = InstalledModMetadata.sanitizePublicHttpUrl(url);
            if (!safe.isEmpty()) {
                urls.add(safe);
            }
        }
        return List.copyOf(new ArrayList<>(urls));
    }

    private static List<String> sanitizeCandidates(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String id : raw) {
            if (out.size() >= 8) {
                break;
            }
            String clean = InstalledModMetadata.sanitizeToken(id, 80).toLowerCase(Locale.ROOT);
            if (!clean.isEmpty()) {
                out.add(clean);
            }
        }
        return List.copyOf(new ArrayList<>(out));
    }
}
