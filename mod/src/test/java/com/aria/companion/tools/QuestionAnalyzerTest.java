package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.aria.companion.tools.QuestionAnalysis.QueryKind;
import java.util.List;
import org.junit.jupiter.api.Test;

class QuestionAnalyzerTest {
    @Test
    void abilityDoesNotImplyAShortfallWithoutACraftingCheck() {
        for (String text : List.of("帮我定一个现在能做的游戏目标", "有没有我能做的事？", "我能做点啥？", "我能不能做点别的？")) {
            assertEquals(QueryKind.GENERAL_MODPACK, QuestionAnalyzer.analyze(text, null).kind(), text);
        }
        for (String text : List.of("铁锭能做什么？", "月光碎片能做啥？")) {
            assertEquals(QueryKind.ITEM_USES, QuestionAnalyzer.analyze(text, null).kind(), text);
        }
        for (String text : List.of("我现在能做盾牌吗？", "能不能做盾牌", "做盾牌还差什么材料？")) {
            var result = QuestionAnalyzer.analyze(text, null);
            assertEquals(QueryKind.MATERIAL_SHORTFALL, result.kind(), text);
            assertEquals("盾牌", result.explicitSubjectQuery(), text);
        }
    }
}
