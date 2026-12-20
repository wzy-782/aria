package com.aria.companion.memory;

import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.providers.SecretRedactor;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure-Java bilingual privacy, secret, prompt-injection, and coordinate filter for durable
 * shared-memory text. Normalizes formatting/zero-width/bidi characters and collapses whitespace
 * once before running bounded, non-backtracking checks on the full input prior to truncation.
 */
public final class SharedMemoryPrivacyFilter {

    private static final int MIN_LONG_DIGIT_RUN = 8;

    private static final List<String> FORBIDDEN_METRIC_TOKENS = List.of(
            "好感度",
            "affection_score",
            "relationship_level",
            "trust_points",
            "punishment_score",
            "惩罚分",
            "relationship_meter",
            "trust_score",
            "backlog_penalty",
            "task_backlog_score",
            "affinity_score",
            "bond_level",
            "惩罚值",
            "信任分",
            "任务积压分");

    private static final Pattern THINK_TAG_PATTERN = Pattern.compile("(?i)</?think\\b");
    private static final Pattern MC_COLOR_CODE_PATTERN = Pattern.compile("\u00A7[0-9a-fk-orA-FK-OR]");

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "(?i)\\b[0-9a-f]{8}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{12}\\b");
    private static final String NUM = "-?\\d{1,12}(?:\\.\\d{1,6})?";
    private static final String Y_NUM = "-?\\d{1,4}(?:\\.\\d{1,4})?";
    private static final String SEP_COMMA_OR_SPACE = "(?> ?[,，] ?| )";
    private static final String SEP_AXIS = "(?> ?[,，] ?| ?)";
    private static final Pattern AXIS_COORD_TRIPLE_PATTERN = Pattern.compile(
            "(?i)\\bx ?[:=：] ?" + NUM + SEP_AXIS
                    + "y ?[:=：] ?" + NUM + SEP_AXIS
                    + "z ?[:=：] ?" + NUM + "\\b");
    private static final Pattern AXIS_XZ_COORD_PATTERN = Pattern.compile(
            "(?i)\\bx ?[:=：] ?" + NUM + SEP_AXIS + "z ?[:=：] ?" + NUM + "\\b");
    private static final Pattern PAREN_COORD_TRIPLE_PATTERN = Pattern.compile(
            "[\\(\\[（【] ?" + NUM + " ?[,，] ?" + NUM + " ?[,，] ?" + NUM + " ?[\\)\\]）】]");
    private static final Pattern EXPLICIT_LABELED_COORD_TRIPLE_PATTERN = Pattern.compile(
            "(?i)(?:\\b(?:pos|position|coords?|coordinates?|location)\\b|坐标|位于)"
                    + "(?> ?[:=：] ?| ?)" + NUM + SEP_COMMA_OR_SPACE + NUM + SEP_COMMA_OR_SPACE + NUM + "(?![\\w-]|\\.\\d)");
    private static final Pattern BARE_COMMA_COORD_TRIPLE_PATTERN = Pattern.compile(
            "(?<![\\w.-])" + NUM + " ?[,，] ?" + NUM + " ?[,，] ?" + NUM + "(?![\\w-]|\\.\\d)");
    private static final Pattern AT_COORD_TRIPLE_PATTERN = Pattern.compile(
            "(?i)\\bat(?> ?[:=：] ?| )" + NUM + " " + Y_NUM + " " + NUM + "(?![\\w-]|\\.\\d)");
    private static final Pattern BARE_SPACE_COORD_TRIPLE_PATTERN = Pattern.compile(
            "(?<![\\w.-])" + NUM + " " + Y_NUM + " " + NUM + "(?![\\w-]|\\.\\d)");
    private static final Pattern SEED_PATTERN = Pattern.compile(
            "(?i)(?:\\b(?:world[_-]?seed|seed)\\b|世界种子|种子)(?> ?[:=：] ?| )-?\\d{1,24}\\b");

    private static final Pattern EXTRA_SECRET_PATTERN = Pattern.compile(
            "(?i)(?:\\bsk-[a-z0-9_-]{3,}+|\\bAIza[a-z0-9_-]{8,}+|\\bgh[pousr]_[a-z0-9]{8,}+|"
                    + "\\bgithub_pat_[a-z0-9_]{10,}+|\\bxox[a-z]-[a-z0-9-]{6,}+|\\bAKIA[0-9A-Z]{12,}+|"
                    + "-----BEGIN [A-Z ]{0,32}PRIVATE KEY-----|"
                    + "\\b(?:api[_-]?key|apikey|access[_-]?token|refresh[_-]?token|auth[_-]?token|"
                    + "client[_-]?secret|secret[_-]?key|password|passwd|passcode|authorization|cookie) ?[:=：] ?\\S++|"
                    + "(?:密钥|口令|密码|验证码|取件码)(?> ?(?:是|为|[:=：]) ?| ?)[A-Za-z0-9_\\-]{3,}+)");

    private static final Pattern PATH_PATTERN = Pattern.compile(
            "(?i)(?:file://\\S*+|jar:\\S*+|(?<![a-z0-9_])[a-z]:[\\\\/]\\S++|"
                    + "(?<![a-z0-9_:/])/(?:home|users|root|tmp|var|opt|etc|mnt|srv|proc|sys)/\\S*+)");

    private static final Pattern REAL_LIFE_FRAMING_PATTERN = Pattern.compile(
            "现实中|现实里|现实生活|现实世界|在现实|生活中|真实生活|三次元|线下生活|"
                    + "(?i)\\b(?:in real life|irl|in my real life|outside the game|real[- ]?world|offline life)\\b");

    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "(?i)(?<![a-z0-9._%+-])[a-z0-9._%+-]++@[a-z0-9.-]{1,253}\\.[a-z]{2,24}\\b");

    private static final Pattern PHONE_OR_CONTACT_PATTERN = Pattern.compile(
            "微信号(?> ?(?:是|为|[:=：]) ?| ?)[A-Za-z0-9_-]{4,}|"
                    + "(?:手机号?|电话号?|座机|联系号码|QQ号|手机尾号|号码尾号|尾号)"
                    + "(?> ?(?:是|为|[:=：]) ?| ?)[\\d*+][\\d*\\-+ ]{2,24}|"
                    + "(?:手机|电话).{0,6}(?:尾号|\\d{4})|"
                    + "(?i)\\b(?:phone(?: number)?|mobile (?:phone|number)|cell (?:phone|number)|"
                    + "cellphone|whatsapp|wechat|last (?:four|4) digits?)\\b|"
                    + "(?<!\\d)(?:\\+?\\d{1,3}[ .-]?)?(?:\\(\\d{2,4}\\)|\\d{3,4})[ .-]\\d{3,4}[ .-]\\d{3,4}(?!\\d)");

    private static final Pattern ID_OR_FINANCE_PATTERN = Pattern.compile(
            "身份证|护照号?|驾驶证|驾照|银行卡|信用卡|借记卡|储蓄卡|社保卡|医保卡|学号|工号|车牌号|"
                    + "银行账号|卡号|门牌号|密码|验证码|取件码|"
                    + "(?i)\\b(?:ssn|social security|credit card|debit card|bank account|passport|"
                    + "driver'?s? license|password|passcode|pin code|otp|2fa|cvv|iban|routing number|"
                    + "id card|national id|license plate|home address|street address|zip code|postal code)\\b");

    private static final Pattern MEDICAL_PATTERN = Pattern.compile(
            "医院|诊所|门诊|复诊|就诊|看病|挂号|体检|住院|手术|处方|病历|化验|牙医|心理咨询|化疗|"
                    + "(?i)\\b(?:hospital|clinic|doctor'?s? appointment|medical appointment|dentist|"
                    + "checkup|follow[- ]?up appointment|prescription|surgery|therapy session|"
                    + "diagnosis|urgent care)\\b");

    private static final Pattern ADDRESS_SCHOOL_WORK_PATTERN = Pattern.compile(
            "家庭住址|我的住址|家住|我住在|快递地址|收货地址|真实姓名|我真名|"
                    + "我家在.{0,12}(?:路|街|道|小区|号楼|单元|室)|"
                    + "(?:省|市|区|县).{1,12}(?:路|街|大道) ?\\d{1,6} ?号|"
                    + "去(?:公司|学校|单位)(?:上班|开会|打卡|面试|考试|报到)|"
                    + "在(?:公司|单位)(?:上班|加班|开会)|"
                    + "(?:大学|中学|小学|高中|初中|幼儿园)(?:上学|接孩子|考试|报到)|"
                    + "(?i)\\b(?:my address is|i live at|i live on|my real name|my full name|my employer|"
                    + "my workplace|my school is|my office is|apartment ?#? ?\\d{1,8}|apt\\.? ?\\d{1,8}|"
                    + "job interview|work meeting|my boss|parent[- ]?teacher|final exam|class schedule)\\b");

    private SharedMemoryPrivacyFilter() {}

    /**
     * Strips Minecraft {@code §x} formatting codes (matching
     * {@code InstalledModMetadata.sanitizeInline}, plus any lone trailing {@code §}), removes
     * zero-width/format/bidi characters, and collapses whitespace and ISO controls to single ASCII
     * spaces (trimmed). Returns {@code raw} directly when already normalized.
     */
    public static String normalizeForInspection(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        if (isAlreadyNormalized(raw)) {
            return raw;
        }
        return normalize(raw, true);
    }

    /**
     * Returns {@code true} when the full raw string contains secrets, prompt-injection payloads,
     * raw JSON/reasoning tags, filesystem paths, forbidden metric tokens, or real-life
     * personal/private information.
     */
    public static boolean containsPrivateOrUnsafeContent(String raw) {
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        if (raw.indexOf('\u00A7') >= 0 && hasSecretInCollapsedRaw(raw)) {
            return true;
        }
        String normalized = normalizeForInspection(raw);
        if (normalized.isEmpty()) {
            return false;
        }
        return screenAndCollapseNormalized(normalized) == null;
    }

    /**
     * Normalizes whitespace/formatting and removes exact coordinate triples, world seeds, and UUIDs.
     */
    public static String scrubCoordinatesAndSeeds(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String normalized = normalizeForInspection(raw);
        if (normalized.isEmpty()) {
            return "";
        }
        String s = scrubExplicitCoordinatesAndSeeds(normalized);
        s = AT_COORD_TRIPLE_PATTERN.matcher(s).replaceAll(" ");
        s = BARE_SPACE_COORD_TRIPLE_PATTERN.matcher(s).replaceAll(" ");
        return collapseSpaces(s);
    }

    /**
     * Normalizes formatting/zero-width characters before redacting secrets and scrubbing
     * coordinates/seeds/UUIDs so split secrets (e.g. {@code sk-abc§adef}, {@code U+200B}-split,
     * or UUID-shaped keys) cannot leak their tail. Returns {@code ""} when a non-standard or
     * obfuscating {@code §} sequence hides a secret.
     */
    public static String redactAndScrubDisplayName(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String normalized = normalizeForInspection(raw);
        if (raw.indexOf('\u00A7') >= 0) {
            String withoutColor = MC_COLOR_CODE_PATTERN.matcher(raw).replaceAll("");
            if (withoutColor.indexOf('\u00A7') >= 0
                    && (hasSecretInCollapsedRaw(withoutColor)
                            || hasSecretInCollapsedRaw(withoutColor.replace("\u00A7", ""))
                            || hasSecretInCollapsedRaw(raw))) {
                return "";
            }
            if (hasSecretInCollapsedRaw(raw.replace("\u00A7", ""))
                    && SecretRedactor.redact(normalized).equals(normalized)) {
                return "";
            }
        }
        if (normalized.isEmpty()) {
            return "";
        }
        String redacted = SecretRedactor.redact(normalized);
        String scrubbed = scrubCoordinatesAndSeeds(redacted);
        return SecretRedactor.redact(scrubbed);
    }

    /**
     * Normalizes and screens the full text for PII/secrets/injection, strips coordinates/seeds
     * once on the clean path, truncates safely at surrogate boundaries, and re-screens if
     * scrubbing or truncation altered the normalized text. Returns {@code ""} if rejected or empty.
     */
    public static String sanitizeForStorage(String raw, int maxChars) {
        if (raw == null || raw.isEmpty() || maxChars <= 0) {
            return "";
        }
        if (raw.indexOf('\u00A7') >= 0 && hasSecretInCollapsedRaw(raw)) {
            return "";
        }
        String normalized = normalizeForInspection(raw);
        if (normalized.isEmpty()) {
            return "";
        }
        String collapsed = screenAndCollapseNormalized(normalized);
        if (collapsed == null) {
            return "";
        }
        String truncated = truncateSurrogateSafe(collapsed, maxChars).trim();
        if (truncated.isEmpty() || !hasLetterOrDigit(truncated)) {
            return "";
        }
        if (!truncated.equals(collapsed) && screenAndScrubNormalized(truncated) == null) {
            return "";
        }
        return truncated;
    }

    private static String screenAndCollapseNormalized(String normalized) {
        String scrubbed = screenAndScrubNormalized(normalized);
        if (scrubbed == null) {
            return null;
        }
        String collapsed = collapseSpaces(scrubbed);
        if (!collapsed.equals(normalized)) {
            String secondScrub = screenAndScrubNormalized(collapsed);
            if (secondScrub == null) {
                return null;
            }
            String secondCollapsed = collapseSpaces(secondScrub);
            if (!secondCollapsed.equals(collapsed)) {
                if (screenAndScrubNormalized(secondCollapsed) == null) {
                    return null;
                }
                collapsed = secondCollapsed;
            }
        }
        return collapsed;
    }

    /**
     * Linear-time, constant-stack check returning {@code true} if {@code text} contains at least 8
     * ASCII digits separated by at most one whitespace character or {@code '-'}.
     */
    static boolean hasLongDigitRun(String text) {
        if (text == null || text.length() < MIN_LONG_DIGIT_RUN) {
            return false;
        }
        int digits = 0;
        boolean sawSeparator = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= '0' && ch <= '9') {
                digits++;
                if (digits >= MIN_LONG_DIGIT_RUN) {
                    return true;
                }
                sawSeparator = false;
            } else if (digits > 0 && !sawSeparator && (ch == '-' || Character.isWhitespace(ch))) {
                sawSeparator = true;
            } else {
                digits = 0;
                sawSeparator = false;
            }
        }
        return false;
    }

    /**
     * Screens an already-normalized string and returns the coordinate-scrubbed text, or
     * {@code null} if the text must be rejected.
     */
    private static String screenAndScrubNormalized(String normalized) {
        if (normalized.contains(SecretRedactor.REDACTED)) {
            return null;
        }
        if (!SecretRedactor.redact(normalized).equals(normalized)
                || EXTRA_SECRET_PATTERN.matcher(normalized).find()) {
            return null;
        }
        if (containsForbiddenMetricToken(normalized)) {
            return null;
        }
        if (THINK_TAG_PATTERN.matcher(normalized).find()
                || PresentationTextGuard.looksLikeRawJson(normalized)
                || PresentationTextGuard.hasPromptInjection(normalized)) {
            return null;
        }
        if (PATH_PATTERN.matcher(normalized).find()
                || REAL_LIFE_FRAMING_PATTERN.matcher(normalized).find()
                || (normalized.indexOf('@') >= 0 && EMAIL_PATTERN.matcher(normalized).find())
                || ID_OR_FINANCE_PATTERN.matcher(normalized).find()
                || MEDICAL_PATTERN.matcher(normalized).find()
                || ADDRESS_SCHOOL_WORK_PATTERN.matcher(normalized).find()) {
            return null;
        }
        // Scrub explicit coordinates/seeds/UUIDs first, then check phone patterns BEFORE stripping
        // "at <3 numbers>" so "call me at 555 123 4567" and "...at 138 0013 8000" are rejected.
        String withoutExplicit = scrubExplicitCoordinatesAndSeeds(normalized);
        if (PHONE_OR_CONTACT_PATTERN.matcher(withoutExplicit).find()) {
            return null;
        }
        String withoutAtCoords = AT_COORD_TRIPLE_PATTERN.matcher(withoutExplicit).replaceAll(" ");
        if (hasLongDigitRun(withoutAtCoords)) {
            return null;
        }
        return BARE_SPACE_COORD_TRIPLE_PATTERN.matcher(withoutAtCoords).replaceAll(" ");
    }

    private static String scrubExplicitCoordinatesAndSeeds(String normalized) {
        String s = AXIS_COORD_TRIPLE_PATTERN.matcher(normalized).replaceAll(" ");
        s = AXIS_XZ_COORD_PATTERN.matcher(s).replaceAll(" ");
        s = PAREN_COORD_TRIPLE_PATTERN.matcher(s).replaceAll(" ");
        s = EXPLICIT_LABELED_COORD_TRIPLE_PATTERN.matcher(s).replaceAll(" ");
        s = BARE_COMMA_COORD_TRIPLE_PATTERN.matcher(s).replaceAll(" ");
        s = SEED_PATTERN.matcher(s).replaceAll(" ");
        s = UUID_PATTERN.matcher(s).replaceAll(" ");
        return s;
    }

    private static boolean hasSecretInCollapsedRaw(String raw) {
        String collapsed = normalize(raw, false);
        return collapsed.contains(SecretRedactor.REDACTED)
                || !SecretRedactor.redact(collapsed).equals(collapsed);
    }

    private static boolean containsForbiddenMetricToken(String normalized) {
        String lower = normalized.toLowerCase(Locale.ROOT);
        for (String token : FORBIDDEN_METRIC_TOKENS) {
            if (lower.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAlreadyNormalized(String raw) {
        int len = raw.length();
        if (raw.charAt(0) == ' ' || raw.charAt(len - 1) == ' ') {
            return false;
        }
        boolean prevSpace = false;
        for (int i = 0; i < len; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7' || isZeroWidthOrBidi(ch) || Character.isISOControl(ch)) {
                return false;
            }
            if (ch == ' ') {
                if (prevSpace) {
                    return false;
                }
                prevSpace = true;
            } else if (isSpaceLike(ch)) {
                return false;
            } else {
                prevSpace = false;
            }
        }
        return true;
    }

    private static String normalize(String raw, boolean stripFormattingCodes) {
        int len = raw.length();
        StringBuilder sb = new StringBuilder(len);
        boolean lastSpace = true;
        for (int i = 0; i < len; i++) {
            char ch = raw.charAt(i);
            if (stripFormattingCodes && ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (isZeroWidthOrBidi(ch)) {
                continue;
            }
            if (ch == ' ' || isSpaceLike(ch) || Character.isISOControl(ch)) {
                if (!lastSpace) {
                    sb.append(' ');
                    lastSpace = true;
                }
                continue;
            }
            sb.append(ch);
            lastSpace = false;
        }
        int outLen = sb.length();
        if (outLen > 0 && sb.charAt(outLen - 1) == ' ') {
            sb.setLength(outLen - 1);
        }
        return sb.toString();
    }

    private static boolean isSpaceLike(char ch) {
        return Character.isWhitespace(ch) || ch == '\u00A0' || ch == '\u2007' || ch == '\u202F';
    }

    private static boolean isZeroWidthOrBidi(char ch) {
        return ch == 0x00AD
                || ch == 0x034F
                || ch == 0x180E
                || (ch >= 0x200B && ch <= 0x200F)
                || (ch >= 0x202A && ch <= 0x202E)
                || (ch >= 0x2060 && ch <= 0x2069)
                || ch == 0xFEFF;
    }

    private static String collapseSpaces(String text) {
        if (text.isEmpty() || isAlreadyNormalized(text)) {
            return text;
        }
        return normalize(text, false);
    }

    private static String truncateSurrogateSafe(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        int end = maxChars;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    private static boolean hasLetterOrDigit(String text) {
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }
}
