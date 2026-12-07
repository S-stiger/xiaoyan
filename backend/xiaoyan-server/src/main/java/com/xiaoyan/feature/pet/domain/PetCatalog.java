package com.xiaoyan.feature.pet.domain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 武器/技能/副本静态目录，数值见 01-玩法与数值设计.md。 */
public final class PetCatalog {

    private PetCatalog() {
    }

    public static final class Item {
        public final String code;
        public final String name;
        public final String type;
        public final String typeText;
        public final int damage;
        public final String effect;

        Item(String code, String name, String type, String typeText, int damage, String effect) {
            this.code = code;
            this.name = name;
            this.type = type;
            this.typeText = typeText;
            this.damage = damage;
            this.effect = effect;
        }

        /** 兼容旧调用，默认 1 级装备。 */
        public Map<String, Object> toMap(int star) {
            return toMap(star, 1);
        }

        public Map<String, Object> toMap(int star, int itemLevel) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", code);
            m.put("name", name);
            m.put("type", type);
            m.put("typeText", typeText);
            m.put("star", star);
            m.put("level", itemLevel);
            m.put("damage", damage);
            m.put("effect", effect);
            return m;
        }
    }

    public static final List<Item> WEAPONS = Arrays.asList(
            new Item("brick", "板砖", "small", "小型", 8, "攻击必定命中"),
            new Item("pan", "平底锅", "medium", "中型", 12, "无额外效果"),
            new Item("spear", "红缨枪", "medium", "中型", 13, "无额外效果"),
            new Item("tornado", "龙卷风", "large", "大型", 16, "力量提高两成"),
            new Item("bat", "棒球棒", "large", "大型", 15, "无额外效果"),
            new Item("meteor", "流星球", "thrown", "投掷", 11, "敏捷提高两成"),
            new Item("pen", "判官笔", "small", "小型", 9, "攻击必定命中"),
            new Item("scratch", "企鹅挠痒", "thrown", "投掷", 6, "每回合造成 5 点持续伤害，持续 6 回合"));

    public static final List<Item> SKILLS = Arrays.asList(
            new Item("strong", "天生大力", "passive", "被动", 0, "每 2 点力量折算 1 点加成，再额外增加 3 点"),
            new Item("agile", "身手敏捷", "passive", "被动", 0, "每 2 点敏捷折算 1 点加成，再额外增加 3 点"),
            new Item("swift", "快人一步", "passive", "被动", 0, "每 2 点速度折算 1 点加成，再额外增加 3 点"),
            new Item("healthy", "强健身躯", "passive", "被动", 0, "每 2 点生命折算 1 点加成，再额外增加 3 点"),
            new Item("balanced", "均衡发展", "passive", "被动", 0, "每 5 点基础属性折算 1 点加成，再额外增加 1 点，四项同时生效"),
            new Item("weaponPro", "武器好手", "passive", "被动", 0, "武器伤害提高两成"),
            new Item("barePro", "肉搏好手", "passive", "被动", 0, "空手伤害提高两成"),
            new Item("sixth", "第六感", "passive", "被动", 0, "三成概率在攻击后反击"),
            new Item("doubleHand", "无影手", "passive", "被动", 0, "每一星提高两个百分点的连击概率"),
            new Item("guard", "霸气护体", "active", "主动", 0, "每场战斗可格挡两次，伤害减半"),
            new Item("reflect", "大海无量", "active", "主动", 0, "把所受伤害全部反弹给对手"),
            new Item("tough", "皮糙肉厚", "passive", "被动", 0, "受到伤害降低两成，五星时降低三成"));

    public static Item weapon(String code) {
        return find(WEAPONS, code);
    }

    public static Item skill(String code) {
        return find(SKILLS, code);
    }

    private static Item find(List<Item> list, String code) {
        for (Item item : list) {
            if (item.code.equals(code)) {
                return item;
            }
        }
        return null;
    }

    /** 历练/副本项目：code、名称、经验、体力、解锁等级。 */
    public static final class Project {
        public final String code;
        public final String name;
        public final int exp;
        public final int stamina;
        public final int minLevel;
        public final boolean dungeon;

        Project(String code, String name, int exp, int stamina, int minLevel, boolean dungeon) {
            this.code = code;
            this.name = name;
            this.exp = exp;
            this.stamina = stamina;
            this.minLevel = minLevel;
            this.dungeon = dungeon;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", code);
            m.put("name", name);
            m.put("exp", exp);
            m.put("staminaCost", stamina);
            m.put("levelMin", minLevel);
            return m;
        }
    }

    public static final List<Project> PROJECTS = Arrays.asList(
            new Project("dummy", "打木桩", 30, 10, 1, false),
            new Project("dungeon_1", "刷副本·初级", 60, 10, 1, true),
            new Project("dungeon_2", "刷副本·中级", 100, 10, 10, true),
            new Project("dungeon_3", "刷副本·高级", 150, 10, 20, true),
            new Project("meditate", "闭关", 50, 20, 1, false));

    public static Project project(String code) {
        for (Project p : PROJECTS) {
            if (p.code.equals(code)) {
                return p;
            }
        }
        return null;
    }

    public static List<Map<String, Object>> availableProjects(int level) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Project p : PROJECTS) {
            if (level >= p.minLevel) {
                list.add(p.toMap());
            }
        }
        return list;
    }

    /** 首次通关副本额外奖励记录：pet_id + dungeon_code 存在即非首通。 */
    public static boolean isDungeon(String code) {
        Project p = project(code);
        return p != null && p.dungeon;
    }
}
