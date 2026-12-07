package com.xiaoyan.feature.pet.domain;

import java.util.Random;

/**
 * 装备掉落规则：升级与副本都有极低概率掉落，宠物等级越高掉落的装备等级越高，
 * 但同一来源的掉率随等级段递减，越高级的装备越难拿到。
 *
 * <pre>
 * 等级段(tier)  宠物等级   掉率系数   升级掉率   副本掉率
 * 1             1-9       1.00      2.0%      1.0%
 * 2             10-19     0.70      1.4%      0.7%
 * 3             20-29     0.50      1.0%      0.5%
 * 4             30-39     0.35      0.7%      0.35%
 * 5             40-49     0.25      0.5%      0.25%
 * </pre>
 */
public final class PetLoot {

    private PetLoot() {
    }

    public static final String SOURCE_LEVEL_UP = "levelup";
    public static final String SOURCE_DUNGEON = "dungeon";

    private static final double[] BASE_CHANCE = {0.02, 0.01}; // 升级 / 副本
    private static final double[] TIER_FACTOR = {1.0, 0.70, 0.50, 0.35, 0.25};

    /** 宠物等级 → 装备等级段 1~5。 */
    public static int tier(int petLevel) {
        if (petLevel <= 1) return 1;
        return Math.min(TIER_FACTOR.length, petLevel / 10 + 1);
    }

    /** 指定来源与宠物等级的实际掉率。 */
    public static double chance(String source, int petLevel) {
        int idx = SOURCE_LEVEL_UP.equals(source) ? 0 : (SOURCE_DUNGEON.equals(source) ? 1 : -1);
        if (idx < 0) return 0;
        return BASE_CHANCE[idx] * TIER_FACTOR[tier(petLevel) - 1];
    }

    /** 掷一次掉落，命中返回 true。 */
    public static boolean roll(Random random, String source, int petLevel) {
        double chance = chance(source, petLevel);
        return chance > 0 && random.nextDouble() < chance;
    }
}
