package com.aria.companion.tools;

import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ModpackInspectionPort;
import com.aria.companion.protocol.ModpackKnowledgePort;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic EN + ZH question classifier and item-subject extractor for J3 turn evidence resolution.
 */
final class QuestionAnalyzer {
    private static final Pattern EXPLICIT_RESOURCE_PATTERN =
            Pattern.compile("(#[a-z0-9_.-]+:[a-z0-9_.-/]+|[a-z0-9_.-]+:[a-z0-9_.-/]+)");

    private static final Pattern EN_CONTRACTION_PATTERN = Pattern.compile(
            "(?i)\\b(won\\s+t|doesn\\s+t|isn\\s+t|can\\s+t)\\b");

    private static final Pattern EN_WRAPPER_PATTERN = Pattern.compile(
            "(?i)\\b(what|am|i|holding|held|in|my|main|hand|is|this|that|it|item|items|used|for|use|uses|of|"
                    + "how|do|does|did|to|craft|make|build|recipe|recipes|process|materials|material|"
                    + "missing|lack|need|needs|needed|require|requires|required|heating|heat|heated|"
                    + "guaranteed|guarantee|chance|probability|output|outputs|byproduct|why|might|wont|"
                    + "doesnt|isnt|not|work|working|fail|failing|and|or|"
                    + "have|enough|can|many|much|count|useful|are|the|chest|container|barrel|shulker|"
                    + "a|an|some|any|please|tell|me|could|you|currently|got|there|inventory|backpack|pocket|left|total)\\b");

    private static final Pattern EN_HAND_ANCHOR_PATTERN = Pattern.compile(
            "(?i)\\b(?:in\\s+my\\s+(?:main\\s+)?hand|holding|held)\\b");

    // Word boundary avoids matching "this villager" as a village location query.
    private static final Pattern EN_THIS_VILLAGE_PATTERN = Pattern.compile("\\bthis village\\b");

    private static final Pattern EN_MODPACK_OVERVIEW_PATTERN = Pattern.compile(
            "\\b(?:modpacks?|mod\\s+packs?|what\\s+mods|which\\s+mods|what\\s+are\\s+the\\s+mods|"
                    + "mods\\s+(?:are\\s+)?(?:in|installed|loaded)|installed\\s+mods|list\\s+(?:of\\s+)?(?:the\\s+)?mods|"
                    + "this\\s+pack|what\\s+dimensions|which\\s+dimensions|dimensions\\s+(?:are\\s+)?in)\\b");

    private static final Pattern EN_SINGULAR_MOD_QUESTION = Pattern.compile(
            "\\b(?:which|what)\\s+mod\\b(?!\\s+packs?\\b)");

    private static final Pattern ZH_CREATURE_ACQUIRE_PATTERN = Pattern.compile(
            "(?:想要|想养|想抓|想找|想驯服|想弄|想得到|想获得|怎么得到|怎么获得|如何得到|如何获得)"
                    + "\\s*[一两几\\d]+\\s*[只条头匹]\\s*([\\p{IsHan}a-z0-9_ ]{1,24}?)"
                    + "(?:该?怎么做|怎么办|呢|吗|[?？!！。，,]|$)");

    private static final Pattern ZH_CREATURE_VERB_PATTERN = Pattern.compile(
            "(?:想养|想抓|想驯服)[^，,。！？!?]{1,24}(?:该?怎么做|怎么办)");

    private static final Pattern EN_GET_PATTERN = Pattern.compile(
            "\\bhow\\s+(?:do\\s+i|to)\\s+get\\s+(?:(?:a|an|some)\\s+)?([a-z0-9_ -]{2,40}?)\\s*(?:[?!.,]|$)");

    private static final Pattern CLAUSE_SPLIT_PATTERN = Pattern.compile("[，,；;。!！?？]+");

    private static final Pattern WHITESPACE_SPLIT_PATTERN = Pattern.compile("\\s+");

    // A feasibility check needs an output, unlike an open use question or a relative clause (能做的…).
    private static final Pattern ZH_CRAFT_CHECK = Pattern.compile(
            "(?:能不能做|能做(?=[^，,。！？!?\\s]{0,48}(?:吗|么|不|[？?])))(?!的|点|些|什么|啥|哪)");

    private static final Pattern ZH_PHRASE_PATTERN = Pattern.compile(
            "(请问|帮我|告诉我|我目前|我现在|我想要|想要|我手里|我背包里|背包里|我包里|包里|我身上|身上|"
                    + "手里|手上|手中|手头|主手|拿的是|拿的|拿着|拿了|这是|"
                    + "这个东西|这东西|那个东西|"
                    + "武器装备|防具装备|玩意儿|玩意|物件|一件|一把|一套|一只|一条|一头|一匹|这件|这把|这套|那件|那把|那套|这个|那个|它|"
                    + "(?<![\\p{IsHan}])(?:物品|装备|防具|武器|工具|道具|衣服)(?![\\p{IsHan}])|"
                    + "有什么用|用来干嘛|干嘛用|干什么用|用途|能做什么|能做啥|可以做什么|能合成什么|能不能做|能做|怎么用|如何使用|"
                    + "怎么合成|怎么做|怎么造|怎么加工|如何合成|如何制作|如何加工|合成表|配方|制作方法|"
                    + "还差什么材料|缺什么材料|还差多少|缺多少|缺少|还差|材料够不够|够不够|能合成吗|材料|"
                    + "我有多少个|我有多少|我有几个|有多少个|有多少|有几个|带了多少|带了几个|存了多少|还剩多少|数量|"
                    + "这个箱子里|箱子里|容器里|木桶里|潜影盒里|里面有什么|有什么有用的东西|有用的东西|好东西|"
                    + "这个机器|这台机器|能处理什么|可以处理什么|能加工什么|可以加工什么|处理什么|加工什么|"
                    + "是否需要加热|需要加热吗|需要加热|要加热吗|需要超级加热|需要热源|要烧吗|"
                    + "必出吗|是必出的吗|必定产出|保证产出|副产物|概率是多少|几率|掉率|"
                    + "为什么不工作|为什么做不出来|为什么不能合成|为什么不能加工|做不出来|不工作|哪里出错|"
                    + "什么东西|什么|是啥|啥|怎么|多少|几个|一个|吗|呢)");

    private static final Pattern ZH_EDGE_PARTICLES =
            Pattern.compile("^(我|你|请|做|拿|合成|制作|造|用|把|将|个|一些|的|吗|呢|啊|吧)+|(吗|呢|啊|吧|嘛|呀|的|了|个)+$");

    private static final Set<String> STOPWORD_TOKENS = Set.of(
            "what", "this", "that", "item", "items", "chest", "container", "barrel", "shulker",
            "hand", "holding", "held", "craft", "recipe", "recipes", "process", "machine", "heating", "heat",
            "guaranteed", "output", "chance", "probability", "work", "working", "missing", "materials",
            "many", "much", "have", "does", "did", "require", "requires", "required", "heated",
            "guarantee", "why", "might", "not", "won", "wont", "doesn", "doesnt", "isn", "isnt",
            "build", "make", "use", "uses", "used", "for", "need", "needs", "needed", "can", "could",
            "please", "tell", "how", "there", "useful", "and", "or",
            "我", "你", "什么", "这个", "箱子", "容器", "手里", "手上", "主手", "拿着", "拿的是", "拿的",
            "材料", "配方", "数量", "有用", "东西", "做", "拿",
            "机器", "加工", "处理", "加热", "必出", "概率", "工作",
            "这个物品", "这件物品", "物品", "装备", "防具", "武器", "工具", "道具", "物件",
            "玩意儿", "玩意", "衣服", "这件", "这把", "这套", "啥", "是啥");

    private QuestionAnalyzer() {}

    static QuestionAnalysis analyze(String playerMessage, ModpackKnowledgePort knowledgePort) {
        String clean = KnowledgeTextNormalizer.sanitizeSingleLine(playerMessage, 400);
        String lower = clean.toLowerCase(Locale.ROOT);

        boolean asksUsesToo = containsAny(
                lower,
                "used for", "use for", "uses of", "what can i make with", "what can i craft with",
                "有什么用", "用来干嘛", "干嘛用", "干什么用", "用途", "能做什么", "能做啥", "能合成什么", "可以做什么");
        boolean hasHandAnchor = detectHandAnchor(lower);
        boolean modpackOverview = !hasHandAnchor && isModpackOverviewQuestion(lower);
        boolean creatureAcquire = !hasHandAnchor && isCreatureAcquisitionQuestion(lower, knowledgePort);
        boolean deictic = hasHandAnchor || containsAny(
                lower,
                "this", "that", "这个", "这东西", "这是", "这件", "这把", "这套", "玩意", "物件");

        QuestionAnalysis.QueryKind kind = classifyKind(lower, asksUsesToo, hasHandAnchor, modpackOverview, creatureAcquire);
        if (modpackOverview && kind == QuestionAnalysis.QueryKind.GENERAL_MODPACK) {
            deictic = false;
        }
        String explicitSubject = extractSubject(
                clean, lower, kind, hasHandAnchor, modpackOverview, creatureAcquire, knowledgePort);
        return new QuestionAnalysis(kind, explicitSubject, deictic, asksUsesToo, hasHandAnchor);
    }

    private static boolean detectHandAnchor(String lower) {
        if (EN_HAND_ANCHOR_PATTERN.matcher(lower).find()) {
            return true;
        }
        return containsAny(lower, "手上", "手里", "手中", "手头", "主手", "拿着", "拿的是", "拿的");
    }

    private static QuestionAnalysis.QueryKind classifyKind(
            String lower,
            boolean asksUsesToo,
            boolean hasHandAnchor,
            boolean modpackOverview,
            boolean creatureAcquire) {
        boolean mentionsContainer = containsAny(
                lower,
                "this chest", "in the chest", "this container", "in this chest", "in this barrel",
                "in this shulker", "useful items",
                "箱子里", "这个箱子", "容器里", "木桶里", "潜影盒里", "里面有什么", "有什么有用的");
        boolean asksCount = containsAny(
                lower,
                "how many", "how much", "count of", "有多少", "有几个", "带了多少", "带了几个", "存了多少", "还剩多少");

        if (mentionsContainer && !asksCount) {
            return QuestionAnalysis.QueryKind.CHEST_CONTENTS;
        }
        if (containsAny(
                lower,
                "why might", "why won't", "why wont", "why doesn't", "why doesnt",
                "why isn't", "why isnt", "not work", "not working", "doesn't work", "won't work",
                "failed to craft", "can't process", "unable to process", "diagnos",
                "为什么不工作", "为什么做不出来", "为什么无法", "为什么不能合成", "为什么不能加工",
                "为什么不触发", "不工作", "做不出来", "加工失败", "哪里出错")) {
            return QuestionAnalysis.QueryKind.RECIPE_DIAGNOSIS;
        }
        if (containsAny(
                lower,
                "require heating", "requires heating", "need heating", "needs heating",
                "require heat", "requires heat", "need heat", "needs heat",
                "superheated", "blaze burner", "heat source", "require a furnace",
                "需要加热", "要加热吗", "是否需要加热", "需要烈焰人", "需要超级加热", "需要热源", "要烧吗")) {
            return QuestionAnalysis.QueryKind.PROCESS_HEATING;
        }
        if (containsAny(
                lower,
                "guaranteed", "drop chance", "chance of", "probability", "byproduct",
                "random output", "weighted result", "必出", "必定产出", "保证产出", "百分之百",
                "概率", "几率", "掉率", "副产物", "随机产物")) {
            return QuestionAnalysis.QueryKind.OUTPUT_PROBABILITY;
        }
        if (!asksUsesToo && containsAny(
                lower,
                "machine process", "does this machine", "can this machine", "what can this process",
                "what does this process", "process in this", "what recipes can", "what recipes does",
                "这个机器", "这台机器", "能处理什么", "可以处理什么", "能加工什么", "可以加工什么",
                "能做什么配方", "处理什么配方")) {
            return QuestionAnalysis.QueryKind.MACHINE_PROCESSING;
        }
        if (!asksUsesToo && (lower.contains("what does") || lower.contains("what can"))
                && containsAny(lower, " process", " smelt", " crush", " press", " infuse", " mix")) {
            return QuestionAnalysis.QueryKind.MACHINE_PROCESSING;
        }
        if (containsAny(
                lower,
                "missing", "shortfall", "do i have enough", "can i craft", "materials needed",
                "what do i need", "还差", "缺什么", "缺少", "缺多少", "材料够", "够不够", "能合成吗")
                || (!asksUsesToo && ZH_CRAFT_CHECK.matcher(lower).find())) {
            return QuestionAnalysis.QueryKind.MATERIAL_SHORTFALL;
        }
        if (asksCount || (containsAny(lower, "do i have") && !containsAny(lower, "do i have enough"))) {
            return QuestionAnalysis.QueryKind.ITEM_COUNT;
        }
        if (!creatureAcquire && containsAny(
                lower,
                "how do i craft", "how to craft", "how do i make", "how to make",
                "how do i process", "how to process", "how do i get", "how to get",
                "recipe for", "recipe of", "how to build",
                "怎么合成", "怎么做", "怎么造", "怎么加工", "如何合成", "如何制作", "如何加工", "合成表", "配方")) {
            return QuestionAnalysis.QueryKind.CRAFTING_RECIPE;
        }
        if (containsAny(
                lower,
                "what am i holding", "in my hand", "in my main hand", "held item",
                "我在拿什么", "我手里", "手上拿", "拿的是什么", "拿着什么", "主手是什么", "主手拿",
                "拿的是啥", "拿着啥", "拿的啥", "手里拿", "在拿什么", "在拿啥",
                "手上是", "手里是", "主手是")) {
            return QuestionAnalysis.QueryKind.HELD_ITEM;
        }
        if (asksUsesToo) {
            return QuestionAnalysis.QueryKind.ITEM_USES;
        }
        boolean locationWord = !hasHandAnchor && (containsAny(
                lower,
                "地方", "群系", "生物群系", "区域", "维度", "世界", "结构", "建筑", "村子", "村庄",
                "place", "biome", "area", "region", "dimension", "world", "structure", "building")
                || isLocationPlaceQuestion(lower));
        if (!locationWord && !modpackOverview && containsAny(
                lower,
                "what is this", "这是什么", "这个是什么", "这是啥", "这个是啥", "手里是什么", "手里是啥", "手上是啥")) {
            return QuestionAnalysis.QueryKind.HELD_ITEM;
        }
        return QuestionAnalysis.QueryKind.GENERAL_MODPACK;
    }

    static boolean isLocationPlaceQuestion(String lower) {
        if (lower == null || lower.isBlank()) {
            return false;
        }
        return containsAny(
                lower,
                "where am i", "where are we", "what place", "which place",
                "what is this place", "what's this place", "what biome", "which biome",
                "what structure", "what dimension", "what world",
                "this place", "this area", "this region", "this biome",
                "this structure", "this building", "this dimension",
                "我们在哪", "我在哪", "现在在哪", "这是哪", "这里在哪",
                "这是什么地方", "这是啥地方", "这个地方", "这地方", "那个地方", "那地方",
                "我们在什么地方", "我在什么地方",
                "这是什么群系", "这个群系", "什么群系", "这是什么生物群系", "这个生物群系",
                "我们在什么群系", "我在什么群系",
                "这是什么结构", "这个结构", "什么结构", "在什么结构", "哪个结构",
                "这是什么建筑", "这个建筑", "什么建筑",
                "这是什么维度", "这个维度", "什么维度", "在哪个维度",
                "这是什么村子", "这个村子", "这是什么村庄", "这个村庄")
                || EN_THIS_VILLAGE_PATTERN.matcher(lower).find();
    }

    static boolean isModpackOverviewQuestion(String lower) {
        if (lower == null || lower.isBlank()) {
            return false;
        }
        if (EN_SINGULAR_MOD_QUESTION.matcher(lower).find() || containsAny(
                lower,
                "this item", "that item", "this block", "that block",
                "this creature", "that creature", "this mob", "this entity", "this machine",
                "这个物品", "这件物品", "这个方块", "这个生物", "这只", "这台机器",
                "come from", "comes from", "added by", "mod adds",
                "is this from", "is that from", "is it from")) {
            return false;
        }
        return EN_MODPACK_OVERVIEW_PATTERN.matcher(lower).find() || containsAny(
                lower,
                "整合包", "模组包", "有哪些模组", "有什么模组", "装了什么模组", "装了哪些模组",
                "有哪些mod", "有什么mod", "装了什么mod", "装了哪些mod", "有哪些维度", "有什么维度");
    }

    private static boolean isCreatureAcquisitionQuestion(String lower, ModpackKnowledgePort knowledgePort) {
        if (containsAny(
                lower,
                "how do i craft", "how to craft", "how do i process", "how to process",
                "recipe for", "recipe of",
                "怎么合成", "如何合成", "如何制作", "怎么加工", "如何加工", "怎么造", "合成表", "配方")) {
            return false;
        }
        Matcher zh = ZH_CREATURE_ACQUIRE_PATTERN.matcher(lower);
        if (zh.find()) {
            String target = zh.group(1).trim();
            if (!target.isEmpty() && matchesRegisteredItem(target, knowledgePort, 880)
                    && !isRegisteredLivingEntity(target, knowledgePort)) {
                return false;
            }
            return true;
        }
        if (ZH_CREATURE_VERB_PATTERN.matcher(lower).find()) {
            return true;
        }
        Matcher en = EN_GET_PATTERN.matcher(lower);
        if (en.find()) {
            String target = en.group(1).trim();
            return !target.isEmpty()
                    && isRegisteredLivingEntity(target, knowledgePort)
                    && !matchesRegisteredItem(target, knowledgePort, 880);
        }
        return false;
    }

    private static boolean isRegisteredLivingEntity(String target, ModpackKnowledgePort knowledgePort) {
        if (knowledgePort == null || target == null || target.isBlank()) {
            return false;
        }
        ModpackInspectionPort.Page<ModpackInspectionPort.EntityInfo> page =
                knowledgePort.searchEntities(target, "", 0, 5);
        if (page == null || page.items().isEmpty()) {
            return false;
        }
        String q = target.trim().toLowerCase(Locale.ROOT);
        String qSpaced = q.replace('_', ' ');
        for (ModpackInspectionPort.EntityInfo entity : page.items()) {
            if ("MISC".equals(entity.category()) || (entity.category().isEmpty() && entity.maxHealth() == null)) {
                continue;
            }
            String id = entity.entityId();
            int colon = id.indexOf(':');
            String path = colon >= 0 ? id.substring(colon + 1) : id;
            String pathSpaced = path.replace('_', ' ');
            String disp = entity.displayName().toLowerCase(Locale.ROOT);
            String en = LocalGuideIndex.englishName(id, "ENTITY").toLowerCase(Locale.ROOT);
            String zh = LocalGuideIndex.chineseName(id, "ENTITY").toLowerCase(Locale.ROOT);
            if (id.equals(q) || path.equals(q) || pathSpaced.equals(qSpaced)
                    || (!disp.isEmpty() && (disp.equals(q) || disp.equals(qSpaced)))
                    || (!en.isEmpty() && (en.equals(q) || en.equals(qSpaced)))
                    || (!zh.isEmpty() && (zh.equals(q) || zh.equals(qSpaced)))) {
                return true;
            }
        }
        return false;
    }

    private static String extractSubject(
            String clean,
            String lower,
            QuestionAnalysis.QueryKind kind,
            boolean hasHandAnchor,
            boolean modpackOverview,
            boolean creatureAcquire,
            ModpackKnowledgePort knowledgePort) {
        if (!hasHandAnchor
                && kind == QuestionAnalysis.QueryKind.GENERAL_MODPACK
                && (isLocationPlaceQuestion(lower) || modpackOverview || creatureAcquire)) {
            Matcher idMatcher = EXPLICIT_RESOURCE_PATTERN.matcher(lower);
            return idMatcher.find() ? idMatcher.group(1) : "";
        }
        if (hasHandAnchor) {
            String[] clauses = CLAUSE_SPLIT_PATTERN.split(clean);
            if (clauses.length >= 2) {
                StringBuilder nonHandClauses = new StringBuilder();
                boolean sawHandClause = false;
                for (String clause : clauses) {
                    String trimmed = clause == null ? "" : clause.trim();
                    if (trimmed.isEmpty()) {
                        continue;
                    }
                    if (detectHandAnchor(trimmed.toLowerCase(Locale.ROOT))) {
                        sawHandClause = true;
                    } else {
                        if (!nonHandClauses.isEmpty()) {
                            nonHandClauses.append(' ');
                        }
                        nonHandClauses.append(trimmed);
                    }
                }
                if (sawHandClause && !nonHandClauses.isEmpty()) {
                    String seg = nonHandClauses.toString();
                    String segSubject = extractSubjectFromSegment(
                            seg, seg.toLowerCase(Locale.ROOT), kind, true, knowledgePort);
                    if (!segSubject.isEmpty()) {
                        return segSubject;
                    }
                }
            }
        }
        return extractSubjectFromSegment(clean, lower, kind, hasHandAnchor, knowledgePort);
    }

    private static String extractSubjectFromSegment(
            String clean,
            String lower,
            QuestionAnalysis.QueryKind kind,
            boolean hasHandAnchor,
            ModpackKnowledgePort knowledgePort) {
        Matcher idMatcher = EXPLICIT_RESOURCE_PATTERN.matcher(lower);
        if (idMatcher.find()) {
            return idMatcher.group(1);
        }

        String stripped = clean
                .replaceAll("[?？!！。，,、\"'“”‘’()（）\\[\\]{}]", " ")
                .trim();

        String noContractions = EN_CONTRACTION_PATTERN.matcher(stripped).replaceAll(" ");
        String enStripped = EN_WRAPPER_PATTERN.matcher(noContractions).replaceAll(" ");
        String zhStripped = ZH_PHRASE_PATTERN.matcher(enStripped).replaceAll(" ");
        String candidate = normalizeCandidateWords(zhStripped);

        if (candidate.isEmpty()) {
            return "";
        }

        int minScore = hasHandAnchor ? 850 : 700;
        String resolved = probeKnownItemOrSingular(candidate, knowledgePort, minScore);
        if (!resolved.isEmpty()) {
            return resolved;
        }

        if (!hasHandAnchor && isTypedItemQueryKind(kind)) {
            return candidate;
        }

        if (knowledgePort != null) {
            int probeMinScore = Math.max(850, minScore);
            List<String> probes = generateCandidateProbes(candidate);
            for (String probe : probes) {
                ModpackKnowledgePort.ItemLookupResult hit = knowledgePort.inspectItem(probe, 1);
                if (hit != null && !hit.items().isEmpty()) {
                    ItemIdentity top = hit.items().get(0);
                    if (KnowledgeTextNormalizer.scoreItemMatch(probe, top) >= probeMinScore) {
                        return top.itemId();
                    }
                }
            }
        }

        return "";
    }

    private static String normalizeCandidateWords(String raw) {
        String collapsed = raw.replaceAll("\\s+", " ").trim();
        collapsed = ZH_EDGE_PARTICLES.matcher(collapsed).replaceAll("").trim();
        if (collapsed.isEmpty()) {
            return "";
        }
        String[] words = WHITESPACE_SPLIT_PATTERN.split(collapsed);
        StringBuilder out = new StringBuilder();
        for (String w : words) {
            String cleaned = ZH_EDGE_PARTICLES.matcher(w).replaceAll("").trim();
            if (cleaned.isEmpty() || STOPWORD_TOKENS.contains(cleaned.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(cleaned);
        }
        String result = out.toString().trim();
        return STOPWORD_TOKENS.contains(result.toLowerCase(Locale.ROOT)) ? "" : result;
    }

    private static boolean isProcessQueryKind(QuestionAnalysis.QueryKind kind) {
        return kind == QuestionAnalysis.QueryKind.MACHINE_PROCESSING
                || kind == QuestionAnalysis.QueryKind.PROCESS_HEATING
                || kind == QuestionAnalysis.QueryKind.OUTPUT_PROBABILITY
                || kind == QuestionAnalysis.QueryKind.RECIPE_DIAGNOSIS;
    }

    private static boolean isTypedItemQueryKind(QuestionAnalysis.QueryKind kind) {
        return kind == QuestionAnalysis.QueryKind.ITEM_COUNT
                || kind == QuestionAnalysis.QueryKind.CRAFTING_RECIPE
                || kind == QuestionAnalysis.QueryKind.ITEM_USES
                || kind == QuestionAnalysis.QueryKind.MATERIAL_SHORTFALL
                || isProcessQueryKind(kind);
    }

    private static String probeKnownItemOrSingular(
            String candidate, ModpackKnowledgePort knowledgePort, int minScore) {
        if (knowledgePort == null) {
            return candidate;
        }
        if (matchesRegisteredItem(candidate, knowledgePort, minScore)) {
            return candidate;
        }
        String lower = candidate.toLowerCase(Locale.ROOT);
        if (lower.endsWith("es") && lower.length() > 3) {
            String noEs = candidate.substring(0, candidate.length() - 2);
            if (matchesRegisteredItem(noEs, knowledgePort, minScore)) {
                return noEs;
            }
        }
        if (lower.endsWith("s") && !lower.endsWith("ss") && lower.length() > 2) {
            String singular = candidate.substring(0, candidate.length() - 1);
            if (matchesRegisteredItem(singular, knowledgePort, minScore)) {
                return singular;
            }
        }
        return "";
    }

    private static boolean matchesRegisteredItem(
            String candidate, ModpackKnowledgePort knowledgePort, int minScore) {
        if (candidate == null || candidate.isBlank() || knowledgePort == null) {
            return false;
        }
        String norm = candidate.trim().toLowerCase(Locale.ROOT);
        if (STOPWORD_TOKENS.contains(norm)) {
            return false;
        }
        ModpackKnowledgePort.ItemLookupResult hit = knowledgePort.inspectItem(candidate, 1);
        if (hit == null || hit.items().isEmpty()) {
            return false;
        }
        ItemIdentity top = hit.items().get(0);
        int requiredScore = candidate.trim().length() < 2 ? Math.max(880, minScore) : minScore;
        return KnowledgeTextNormalizer.scoreItemMatch(candidate, top) >= requiredScore;
    }

    private static List<String> generateCandidateProbes(String stripped) {
        List<String> probes = new ArrayList<>();
        String[] words = stripped.split("\\s+");
        for (int len = Math.min(3, words.length); len >= 1; len--) {
            for (int i = 0; i + len <= words.length; i++) {
                StringBuilder sb = new StringBuilder();
                for (int j = 0; j < len; j++) {
                    if (j > 0) {
                        sb.append(' ');
                    }
                    sb.append(words[i + j]);
                }
                String phrase = sb.toString().trim();
                if (phrase.length() >= 2 && !STOPWORD_TOKENS.contains(phrase.toLowerCase(Locale.ROOT))) {
                    probes.add(phrase);
                }
            }
        }
        return probes;
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
