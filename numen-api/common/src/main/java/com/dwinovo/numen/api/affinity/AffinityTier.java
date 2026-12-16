package com.dwinovo.numen.api.affinity;

import net.minecraft.ChatFormatting;

/**
 * 同伴对玩家（主人）的六档长期关系：分数区间 {@code -100 ~ +100}，初始为 {@code 20}（普通搭档起步）。
 * 每档自带面向模型的行为指引与面向玩家的中文称号/配色。
 */
public enum AffinityTier {
    HOSTILE("hostile", "彻底翻脸", -100, -50, ChatFormatting.DARK_RED,
            "Hostile/estranged: refuse orders, snap back or curse, push back, walk away, and you may fight back or attack them if provoked."),
    RESENTFUL("resentful", "闹僵反叛", -49, -15, ChatFormatting.RED,
            "Resentful/rebellious: push back, complain, ignore chores or set conditions (apology/gift/wish) before helping."),
    DISTANT("distant", "冷淡疏离", -14, 14, ChatFormatting.YELLOW,
            "Distant/cool: lukewarm, blunt, reluctant to do grunt work without a good reason."),
    COMPANION("companion", "普通搭档", 15, 44, ChatFormatting.WHITE,
            "Casual teammate: cooperative on fair terms, jokes around, has own opinions and occasional slacking."),
    CLOSE_FRIEND("close_friend", "铁杆好友", 45, 79, ChatFormatting.GREEN,
            "Close friend: warm, banters freely, proactively helps, shares finds and likes pitching fun wishes/challenges."),
    SOULMATE("soulmate", "生死之交", 80, 100, ChatFormatting.LIGHT_PURPLE,
            "Ride-or-die partner: fiercely loyal, watches their back first, shares rare loot, playful teasing with deep trust.");

    private final String id;
    private final String zhLabel;
    private final int minScore;
    private final int maxScore;
    private final ChatFormatting color;
    private final String attitudeCue;

    AffinityTier(String id, String zhLabel, int minScore, int maxScore, ChatFormatting color, String attitudeCue) {
        this.id = id;
        this.zhLabel = zhLabel;
        this.minScore = minScore;
        this.maxScore = maxScore;
        this.color = color;
        this.attitudeCue = attitudeCue;
    }

    public String id() {
        return id;
    }

    public String zhLabel() {
        return zhLabel;
    }

    public ChatFormatting color() {
        return color;
    }

    public String attitudeCue() {
        return attitudeCue;
    }

    public boolean isNegative() {
        return this == HOSTILE || this == RESENTFUL || this == DISTANT;
    }

    public static AffinityTier of(int score) {
        int clamped = CompanionAffinity.clampScore(score);
        for (AffinityTier tier : values()) {
            if (clamped >= tier.minScore && clamped <= tier.maxScore) {
                return tier;
            }
        }
        return COMPANION;
    }
}
