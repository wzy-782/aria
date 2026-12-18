package com.aria.companion.providers;

import com.aria.companion.protocol.PlanningCompanionId;

/**
 * Companion identity opening prompt text for cloud inference requests.
 */
final class CompanionPersonaPrompt {

    private CompanionPersonaPrompt() {}

    static String identityOpeningLine(PlanningCompanionId companion) {
        PlanningCompanionId resolved = companion == null ? PlanningCompanionId.ARIA : companion;
        return "你是 Minecraft 冒险旅伴 "
                + resolved.displayName()
                + "，默认使用自然、简明的简体中文回答玩家关于当前整合包、配方、物品与库存的问题。";
    }
}
