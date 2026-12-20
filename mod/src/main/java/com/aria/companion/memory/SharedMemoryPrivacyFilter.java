package com.aria.companion.memory;

import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.providers.SecretRedactor;
import java.util.regex.Pattern;

/**
 * Pure-Java bilingual privacy, secret, prompt-injection, and coordinate filter for durable
 * shared-memory text. Always inspects the full input before any truncation.
 */
public final class SharedMemoryPrivacyFilter {

    private static final Pattern THINK_TAG_PATTERN = Pattern.compile("(?i)</?think\\b[^>]*>");

    private static final Pattern UUID_PATTERN = Pattern.compile(
            "(?i)\\b[0-9a-f]{8}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{12}\\b");
    private static final Pattern AXIS_COORD_TRIPLE_PATTERN = Pattern.compile(
            "(?i)\\bx\\s*[:=：]\\s*-?\\d+(?:\\.\\d+)?\\s*[,，]?\\s*y\\s*[:=：]\\s*-?\\d+(?:\\.\\d+)?\\s*[,，]?\\s*z\\s*[:=：]\\s*-?\\d+(?:\\.\\d+)?\\b");
    private static final Pattern AXIS_XZ_COORD_PATTERN = Pattern.compile(
            "(?i)\\bx\\s*[:=：]\\s*-?\\d+(?:\\.\\d+)?\\s*[,，]?\\s*z\\s*[:=：]\\s*-?\\d+(?:\\.\\d+)?\\b");
    private static final Pattern PAREN_COORD_TRIPLE_PATTERN = Pattern.compile(
            "[\\(\\[（【]\\s*-?\\d+(?:\\.\\d+)?\\s*[,，]\\s*-?\\d+(?:\\.\\d+)?\\s*[,，]\\s*-?\\d+(?:\\.\\d+)?\\s*[\\)\\]）】]");
    private static final Pattern LABELED_COORD_TRIPLE_PATTERN = Pattern.compile(
            "(?i)(?:\\b(?:at|pos|position|coords?|coordinates?|location)\\b|坐标|位于)\\s*[:=：]?\\s*-?\\d+(?:\\.\\d+)?(?:\\s*[,，]\\s*|\\s+)-?\\d+(?:\\.\\d+)?(?:\\s*[,，]\\s*|\\s+)-?\\d+(?:\\.\\d+)?");
    private static final Pattern BARE_COMMA_COORD_TRIPLE_PATTERN = Pattern.compile(
            "(?<![\\w.-])-?\\d+(?:\\.\\d+)?\\s*[,，]\\s*-?\\d+(?:\\.\\d+)?\\s*[,，]\\s*-?\\d+(?:\\.\\d+)?(?![\\w.-])");
    private static final Pattern SEED_PATTERN = Pattern.compile(
            "(?i)(?:\\b(?:world[_-]?seed|seed)\\b|世界种子|种子)\\s*[:=：\\s]\\s*-?\\d+\\b");

    private static final Pattern EXTRA_SECRET_PATTERN = Pattern.compile(
            "(?i)(?:\\bsk-[a-z0-9_-]{3,}|\\bAIza[a-z0-9_-]{8,}|\\bgh[pousr]_[a-z0-9]{8,}|"
                    + "\\bgithub_pat_[a-z0-9_]{10,}|\\bxox[a-z]-[a-z0-9-]{6,}|\\bAKIA[0-9A-Z]{12,}|"
                    + "-----BEGIN [A-Z ]*PRIVATE KEY-----|"
                    + "\\b(?:api[_-]?key|apikey|access[_-]?token|refresh[_-]?token|auth[_-]?token|"
                    + "client[_-]?secret|secret[_-]?key|password|passwd|passcode|authorization|cookie)\\s*[:=：]\\s*\\S+|"
                    + "(?:密钥|口令|密码|验证码|取件码)\\s*(?:是|为|[:=：])?\\s*[A-Za-z0-9_\\-]{3,})");

    private static final Pattern PATH_PATTERN = Pattern.compile(
            "(?i)(?:file://\\S*|jar:\\S*|(?<![a-z0-9_])[a-z]:[\\\\/]\\S+|"
                    + "(?<![a-z0-9_:/])/(?:home|users|root|tmp|var|opt|etc|mnt|srv|proc|sys)/\\S*)");

    private static final Pattern REAL_LIFE_FRAMING_PATTERN = Pattern.compile(
            "现实中|现实里|现实生活|现实世界|在现实|生活中|真实生活|三次元|线下生活|"
                    + "(?i)\\b(?:in real life|irl|in my real life|outside the game|real[- ]?world|offline life)\\b");

    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "(?i)\\b[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}\\b");

    private static final Pattern PHONE_OR_CONTACT_PATTERN = Pattern.compile(
            "(?:手机号?|电话号?|座机|联系号码|微信号|QQ号|手机尾号|号码尾号|尾号)\\s*(?:是|为|[:=：])?\\s*[\\d*\\-+\\s]{3,}|"
                    + "(?:手机|电话).{0,6}(?:尾号|\\d{4,})|"
                    + "(?i)\\b(?:phone(?:\\s+number)?|mobile(?:\\s+number)?|cell(?:\\s+number)?|"
                    + "whatsapp|wechat|last\\s+(?:four|4)\\s+digits?)\\b|"
                    + "(?<!\\d)(?:\\+?\\d{1,3}[\\s.-]?)?(?:\\(\\d{2,4}\\)|\\d{3,4})[\\s.-]\\d{3,4}[\\s.-]\\d{3,4}(?!\\d)");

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
            "家庭住址|我的住址|家住|快递地址|收货地址|真实姓名|我真名|"
                    + "我家在.{0,12}(?:路|街|道|小区|号楼|单元|室)|"
                    + "(?:省|市|区|县).{1,12}(?:路|街|大道)\\s*\\d+\\s*号|"
                    + "去(?:公司|学校|单位)(?:上班|开会|打卡|面试|考试|报到)|"
                    + "在(?:公司|单位)(?:上班|加班|开会)|"
                    + "(?:大学|中学|小学|高中|初中|幼儿园)(?:上学|接孩子|考试|报到)|"
                    + "(?i)\\b(?:my address is|i live at|my real name|my full name|my employer|"
                    + "my workplace|my school is|my office is|apartment\\s*#?\\s*\\d+|apt\\.?\\s*\\d+|"
                    + "job interview|work meeting|my boss|parent[- ]?teacher|final exam|class schedule)\\b");

    private static final Pattern LONG_DIGIT_RUN_PATTERN = Pattern.compile(
            "(?<!\\d)(?:\\d[\\s-]?){7,}\\d(?!\\d)");

    private SharedMemoryPrivacyFilter() {}

    /**
     * Returns {@code true} when the full raw string contains secrets, prompt-injection payloads,
     * raw JSON/reasoning tags, filesystem paths, or real-life personal/private information.
     */
    public static boolean containsPrivateOrUnsafeContent(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        if (raw.contains(SecretRedactor.REDACTED)) {
            return true;
        }
        String redacted = SecretRedactor.redact(raw);
        if (!redacted.equals(raw) || EXTRA_SECRET_PATTERN.matcher(raw).find()) {
            return true;
        }
        if (THINK_TAG_PATTERN.matcher(raw).find()
                || PresentationTextGuard.looksLikeRawJson(raw)
                || PresentationTextGuard.hasPromptInjection(raw)) {
            return true;
        }
        if (PATH_PATTERN.matcher(raw).find()
                || REAL_LIFE_FRAMING_PATTERN.matcher(raw).find()
                || EMAIL_PATTERN.matcher(raw).find()
                || ID_OR_FINANCE_PATTERN.matcher(raw).find()
                || MEDICAL_PATTERN.matcher(raw).find()
                || ADDRESS_SCHOOL_WORK_PATTERN.matcher(raw).find()) {
            return true;
        }
        String withoutCoords = scrubCoordinatesAndSeeds(raw);
        return PHONE_OR_CONTACT_PATTERN.matcher(withoutCoords).find()
                || LONG_DIGIT_RUN_PATTERN.matcher(withoutCoords).find();
    }

    /**
     * Removes exact coordinate triples, world seeds, and UUIDs from text.
     */
    public static String scrubCoordinatesAndSeeds(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String s = AXIS_COORD_TRIPLE_PATTERN.matcher(raw).replaceAll(" ");
        s = AXIS_XZ_COORD_PATTERN.matcher(s).replaceAll(" ");
        s = PAREN_COORD_TRIPLE_PATTERN.matcher(s).replaceAll(" ");
        s = LABELED_COORD_TRIPLE_PATTERN.matcher(s).replaceAll(" ");
        s = BARE_COMMA_COORD_TRIPLE_PATTERN.matcher(s).replaceAll(" ");
        s = SEED_PATTERN.matcher(s).replaceAll(" ");
        s = UUID_PATTERN.matcher(s).replaceAll(" ");
        return s;
    }

    /**
     * Screens the full text for PII/secrets/injection, strips coordinates/seeds, normalizes to a
     * single line without control/bidi characters, and truncates safely at surrogate boundaries.
     * Returns {@code ""} if rejected or empty.
     */
    public static String sanitizeForStorage(String raw, int maxChars) {
        if (raw == null || raw.isBlank() || maxChars <= 0) {
            return "";
        }
        if (containsPrivateOrUnsafeContent(raw)) {
            return "";
        }
        String scrubbed = scrubCoordinatesAndSeeds(raw);
        String singleLine = collapseSingleLine(scrubbed);
        String truncated = truncateSurrogateSafe(singleLine, maxChars).trim();
        if (truncated.isEmpty() || !hasLetterOrDigit(truncated)) {
            return "";
        }
        if (THINK_TAG_PATTERN.matcher(truncated).find()
                || PresentationTextGuard.looksLikeRawJson(truncated)
                || PresentationTextGuard.hasPromptInjection(truncated)) {
            return "";
        }
        return truncated;
    }

    private static String collapseSingleLine(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        boolean lastSpace = true;
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if ((ch >= 0x202A && ch <= 0x202E) || (ch >= 0x2066 && ch <= 0x2069) || ch == 0x200B || ch == 0xFEFF) {
                continue;
            }
            if (Character.isWhitespace(ch) || Character.isISOControl(ch)) {
                if (!lastSpace) {
                    sb.append(' ');
                    lastSpace = true;
                }
                continue;
            }
            sb.append(ch);
            lastSpace = false;
        }
        int len = sb.length();
        while (len > 0 && sb.charAt(len - 1) == ' ') {
            len--;
        }
        return sb.substring(0, len);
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
