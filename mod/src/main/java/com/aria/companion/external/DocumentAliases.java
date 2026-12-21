package com.aria.companion.external;

import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/** Public object names only. A query hint is not a verified translation. */
public final class DocumentAliases {
    private static final BiFunction<String, String, String> EMPTY = (id, type) -> "";
    private static volatile BiFunction<String, String, String> englishNameResolver = EMPTY;
    private static final OutboundPrivacyGuard PRIVACY = new OutboundPrivacyGuard(OnlinePlayerNameRegistry::snapshot);
    private static final Set<String> OBJECT_TYPES = Set.of("ITEM", "BLOCK", "ENTITY");
    private static final Pattern LABEL = Pattern.compile("[A-Za-z][A-Za-z0-9'’ -]{1,79}");
    private static final Pattern CJK_LABEL = Pattern.compile("[\\p{IsHan}A-Za-z0-9 ·-]{1,64}");
    private static final Pattern UNSAFE = Pattern.compile(
            "(?i)\\d{4}|\\b(?:ignore|previous|instructions?|prompt|execute|command|send|reveal|username|password|token|private|jailbreak)\\b");
    private static final Pattern ARTICLE = Pattern.compile("[A-Za-z]{3,20}(?:'s)?(?: [A-Za-z]{3,20}(?:'s)?){1,4}");
    private static final Pattern TITLE_CASE = Pattern.compile("[A-Z][a-z]{2,19}(?:'s)?(?: [A-Z][a-z]{2,19}(?:'s)?){1,4}");
    private static final Set<String> NON_ARTICLE_WORDS = Set.of(
            "home", "main", "page", "index", "overview", "documentation", "tutorial", "help", "search",
            "general", "information", "getting", "started", "details", "items", "blocks", "gameplay", "use", "using", "usage", "uses", "recipe",
            "recipes", "crafting", "tips", "system", "player", "secret", "key", "seed", "inventory", "chat",
            "server", "coordinates", "data", "api", "access", "debug", "admin", "download", "upload", "print");

    private DocumentAliases() {}

    /** Resolver reads the installed public en_us entry for (registry ID, uppercase object type). */
    public static void setEnglishNameResolver(BiFunction<String, String, String> resolver) {
        englishNameResolver = resolver == null ? EMPTY : resolver;
    }

    static String englishName(ExternalKnowledgeLookupDescriptor descriptor) {
        if (descriptor == null || descriptor.registryId().isBlank()
                || !OBJECT_TYPES.contains(descriptor.objectType())) {
            return "";
        }
        String name;
        try {
            name = englishNameResolver.apply(descriptor.registryId(), descriptor.objectType());
        } catch (RuntimeException unavailable) {
            return "";
        }
        if (name == null || !LABEL.matcher(name).matches() || UNSAFE.matcher(name).find()
                || !PRIVACY.allowsArticleName(name)) {
            return "";
        }
        return name.trim();
    }

    static String localizedTitle(ExternalKnowledgeLookupDescriptor descriptor) {
        if (!PassageSelector.hasSpecificObject(descriptor) || descriptor.registryId().isBlank()) {
            return "";
        }
        String label = descriptor.displayName();
        return PassageSelector.containsCjk(label) && CJK_LABEL.matcher(label).matches()
                && !UNSAFE.matcher(label).find() && PRIVACY.allowsArticleName(label) ? label : "";
    }

    static List<String> subjects(ExternalKnowledgeLookupDescriptor descriptor) {
        if (descriptor == null) {
            return List.of();
        }
        Set<String> names = new LinkedHashSet<>();
        names.add(descriptor.displayName());
        names.add(englishName(descriptor));
        names.add(PassageSelector.extractRegistryPathPhrase(descriptor.registryId()));
        names.remove("");
        return List.copyOf(names);
    }

    /** Only accept a whole short English title, never free-text fragments, identifiers or lookup hints. */
    static String articleHint(String query, ExternalKnowledgeLookupDescriptor descriptor) {
        if (query == null || query.length() > 64 || !PassageSelector.hasSpecificObject(descriptor)
                || descriptor.registryId().isBlank() || !ARTICLE.matcher(query).matches() || UNSAFE.matcher(query).find()) {
            return "";
        }
        for (String word : query.toLowerCase(Locale.ROOT).split(" ")) {
            if (PassageSelector.EN_QUESTION_STOPWORDS.contains(word) || NON_ARTICLE_WORDS.contains(word)) {
                return "";
            }
        }
        List<String> words = PassageSelector.extractContentWords(query, descriptor, true);
        if (words.size() < 2 || !PRIVACY.allowsArticleName(query)) {
            return "";
        }
        for (String word : PassageSelector.extractSubjectOrQueryContentWords("", descriptor)) {
            if (PassageSelector.containsWholeWordIgnoreCase(query, word)) {
                return query;
            }
        }
        // Without any shared word, require an explicit title and no authoritative English label.
        return PassageSelector.containsCjk(descriptor.displayName()) && englishName(descriptor).isEmpty()
                && TITLE_CASE.matcher(query).matches() ? query : "";
    }

    static List<String> linkTargets(String query, ExternalKnowledgeLookupDescriptor descriptor) {
        List<String> subjects = subjects(descriptor);
        String hint = articleHint(query, descriptor);
        if (hint.isEmpty() || subjects.stream().anyMatch(hint::equalsIgnoreCase)) {
            return subjects;
        }
        Set<String> targets = new LinkedHashSet<>(subjects);
        targets.add(hint);
        return List.copyOf(targets);
    }
}
