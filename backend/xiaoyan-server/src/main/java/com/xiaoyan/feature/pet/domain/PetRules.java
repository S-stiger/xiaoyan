package com.xiaoyan.feature.pet.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 经验表、成长、派生属性、战力公式。全部服务端权威。 */
public final class PetRules {

    private PetRules() {
    }

    /** 索引 = 当前等级 - 1，值为升到下一级所需经验；最后一档用于 49 级封顶。 */
    private static final int[] EXP_STEPS = {
            40, 80, 120, 160, 210, 260, 320, 370, 430, 490,
            550, 610, 680, 750, 810, 880, 950, 1020, 1090, 1200,
            1350, 1550, 1800, 2100, 2450, 2850, 3300, 3800, 4350, 4950,
            5600, 6300, 7050, 7850, 8700, 9600, 10550, 11550, 12600, 13700,
            14850, 16050, 17300, 18600, 19950, 21350, 22800, 24300
    };

    public static final int MAX_LEVEL = EXP_STEPS.length + 1;

    public static int expToNext(int level) {
        if (level < 1 || level > EXP_STEPS.length) {
            return 0;
        }
        return EXP_STEPS[level - 1];
    }

    public static String title(int level) {
        if (level >= 30) return "乐斗强者";
        if (level >= 20) return "乐斗好手";
        if (level >= 10) return "乐斗新星";
        return "乐斗小菜";
    }

    public static int titleBonus(int level) {
        if (level >= 30) return 100;
        if (level >= 20) return 50;
        if (level >= 10) return 20;
        return 0;
    }

    /** 返回升级次数与剩余经验（就地修改传入的 pet 状态由调用方负责）。 */
    public static final class LevelResult {
        public int levelsGained;
        public long expLeft;
    }

    public static LevelResult applyExp(int level, long exp, long gain) {
        LevelResult r = new LevelResult();
        long total = exp + gain;
        while (level + r.levelsGained < MAX_LEVEL) {
            int need = expToNext(level + r.levelsGained);
            if (total < need) break;
            total -= need;
            r.levelsGained++;
        }
        r.expLeft = total;
        return r;
    }

    /** 派生属性：传入四维基础值 + 已装备技能 code→star。 */
    public static Map<String, Object> derived(int life, int strength, int agility, int speed,
                                               Map<String, Integer> equippedSkills,
                                               Map<String, Object> state) {
        int lifeTotal = life;
        int strTotal = strength;
        int agiTotal = agility;
        int spdTotal = speed;

        if (has(equippedSkills, "strong")) strTotal += strength / 2 + 3;
        if (has(equippedSkills, "agile")) agiTotal += agility / 2 + 3;
        if (has(equippedSkills, "swift")) spdTotal += speed / 2 + 3;
        if (has(equippedSkills, "healthy")) lifeTotal += life / 2 + 3;
        if (has(equippedSkills, "balanced")) {
            lifeTotal += life / 5 + 1;
            strTotal += strength / 5 + 1;
            agiTotal += agility / 5 + 1;
            spdTotal += speed / 5 + 1;
        }
        int stateBonus = state == null ? 0 : ((Number) state.getOrDefault("attrBonus", 0)).intValue();
        lifeTotal += stateBonus;
        strTotal += stateBonus;
        agiTotal += stateBonus;
        spdTotal += stateBonus;

        double dodge = agiTotal <= 50 ? agiTotal * 0.008 : Math.min(0.60, 0.40 + (agiTotal - 50) * 0.0025);
        double crit = Math.min(0.30, 0.05 + strTotal * 0.001);
        int attacks = Math.min(4, 1 + spdTotal / 20);
        double combo = Math.min(0.30, 0.20 + (equippedSkills.containsKey("doubleHand")
                ? equippedSkills.get("doubleHand") * 0.02 : 0));
        double reduce = 0;
        if (has(equippedSkills, "tough")) {
            int star = equippedSkills.get("tough");
            reduce = star >= 5 ? 0.30 : 0.20;
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("life", lifeTotal);
        m.put("strength", strTotal);
        m.put("agility", agiTotal);
        m.put("speed", spdTotal);
        m.put("hit", 0);
        m.put("dodge", dodge);
        m.put("crit", crit);
        m.put("combo", combo);
        m.put("attacks", attacks);
        m.put("damageReduce", reduce);
        return m;
    }

    /** 兼容旧调用（装备等级按 1 级计）。 */
    public static int power(Map<String, Object> derived, int weaponStars, int skillStars, int level) {
        return power(derived, weaponStars, skillStars, level, 0, 0);
    }

    /**
     * 战力 = round(最大生命 + 力量×6 + 敏捷×5 + 速度×7 + 武器总星级×20 + 技能总星级×15
     * + 武器等级总和×10 + 技能等级总和×8 + 称号加成)。
     */
    public static int power(Map<String, Object> derived, int weaponStars, int skillStars, int level,
                            int weaponLevels, int skillLevels) {
        int life = ((Number) derived.get("life")).intValue();
        int str = ((Number) derived.get("strength")).intValue();
        int agi = ((Number) derived.get("agility")).intValue();
        int spd = ((Number) derived.get("speed")).intValue();
        return Math.round(life + str * 6f + agi * 5f + spd * 7f
                + weaponStars * 20f + skillStars * 15f
                + weaponLevels * 10f + skillLevels * 8f
                + titleBonus(level));
    }

    private static boolean has(Map<String, Integer> skills, String code) {
        return skills.containsKey(code);
    }

    public static Map<String, Object> stateFor(int battleCount, int streak, int level) {
        Map<String, Object> state = new LinkedHashMap<>();
        int attrBonus = 0;
        double damageBonus = 0;
        String label = "";
        if (battleCount >= 4 && streak >= 0) {
            state.put("状态大好", true);
            attrBonus += 2;
            label = "状态大好";
        }
        if (streak <= -3) {
            state.put("怒了", true);
            attrBonus += 3;
            label = "怒了";
        }
        if (level <= 4) {
            damageBonus -= 0.5; // 乱棍打死老师傅：受伤减少 50%，由战斗层按减伤处理
            state.put("乱棍打死老师傅", true);
        }
        state.put("attrBonus", attrBonus);
        state.put("damageBonus", damageBonus);
        state.put("label", label);
        return state;
    }
}
