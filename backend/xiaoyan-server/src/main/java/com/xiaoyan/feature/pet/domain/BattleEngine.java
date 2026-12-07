package com.xiaoyan.feature.pet.domain;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** 回合战斗引擎：圆桌判定、伤害、连击、反击、格挡、反伤，全部服务端随机。 */
public final class BattleEngine {

    private BattleEngine() {
    }

    private static final Random RANDOM = new SecureRandom();
    private static final int MAX_ROUNDS = 20;

    /** 参战方快照。 */
    public static final class Fighter {
        public String name;
        public int hp;
        public final int maxHp;
        public final int strength;
        public final int agility;
        public final int speed;
        public final double dodge;
        public final double crit;
        public final double combo;
        public final double reduce;
        public final int attacks;
        public final PetCatalog.Item weapon;
        public final int weaponStar;
        public final int weaponLevel;
        public final Map<String, Integer> skills;
        public int guardLeft;
        public boolean reflected;
        public int bleedRounds;

        public Fighter(String name, int hp, int strength, int agility, int speed,
                       double dodge, double crit, double combo, double reduce, int attacks,
                       PetCatalog.Item weapon, int weaponStar, Map<String, Integer> skills) {
            this(name, hp, strength, agility, speed, dodge, crit, combo, reduce, attacks,
                    weapon, weaponStar, 0, skills);
        }

        public Fighter(String name, int hp, int strength, int agility, int speed,
                       double dodge, double crit, double combo, double reduce, int attacks,
                       PetCatalog.Item weapon, int weaponStar, int weaponLevel,
                       Map<String, Integer> skills) {
            this.name = name;
            this.hp = hp;
            this.maxHp = hp;
            this.strength = strength;
            this.agility = agility;
            this.speed = speed;
            this.dodge = dodge;
            this.crit = crit;
            this.combo = combo;
            this.reduce = reduce;
            this.attacks = attacks;
            this.weapon = weapon;
            this.weaponStar = weaponStar;
            this.weaponLevel = weaponLevel;
            this.skills = skills;
            this.guardLeft = skills.containsKey("guard") ? 2 : 0;
        }
    }

    public static final class Outcome {
        public final String result;
        public final List<Map<String, Object>> rounds;
        public final int selfHpLeft;

        Outcome(String result, List<Map<String, Object>> rounds, int selfHpLeft) {
            this.result = result;
            this.rounds = rounds;
            this.selfHpLeft = selfHpLeft;
        }
    }

    public static Outcome fight(Fighter self, Fighter foe) {
        List<Map<String, Object>> rounds = new ArrayList<>();
        boolean selfFirst = decideFirst(self, foe);
        Fighter first = selfFirst ? self : foe;
        Fighter second = selfFirst ? foe : self;

        for (int round = 1; round <= MAX_ROUNDS && self.hp > 0 && foe.hp > 0; round++) {
            Map<String, Object> log = new LinkedHashMap<>();
            log.put("round", round);
            List<Map<String, Object>> events = new ArrayList<>();
            turn(first, second, events);
            if (second.hp > 0) {
                turn(second, first, events);
            }
            applyBleed(self, events);
            applyBleed(foe, events);
            log.put("events", events);
            log.put("selfHp", self.hp);
            log.put("foeHp", foe.hp);
            rounds.add(log);
        }

        String result;
        if (self.hp > 0 && foe.hp <= 0) {
            result = "WIN";
        } else if (self.hp <= 0 && foe.hp > 0) {
            result = "LOSE";
        } else if (self.hp <= 0 && foe.hp <= 0) {
            result = "LOSE";
        } else {
            result = ((double) self.hp / self.maxHp) >= ((double) foe.hp / foe.maxHp) ? "WIN" : "LOSE";
        }
        return new Outcome(result, rounds, Math.max(0, self.hp));
    }

    private static boolean decideFirst(Fighter a, Fighter b) {
        if (a.speed != b.speed) return a.speed > b.speed;
        if (a.agility != b.agility) return a.agility > b.agility;
        return RANDOM.nextBoolean();
    }

    private static void turn(Fighter attacker, Fighter defender, List<Map<String, Object>> events) {
        int strikes = attacker.attacks;
        if (attacker.skills.containsKey("doubleHand") && RANDOM.nextDouble() < attacker.combo) {
            strikes++;
        }
        for (int i = 0; i < strikes; i++) {
            strike(attacker, defender, events, i > 0);
            if (defender.hp <= 0) break;
        }
    }

    private static void strike(Fighter attacker, Fighter defender, List<Map<String, Object>> events, boolean combo) {
        boolean mustHit = attacker.weapon != null
                && ("brick".equals(attacker.weapon.code) || "pen".equals(attacker.weapon.code));
        if (!mustHit && RANDOM.nextDouble() < defender.dodge) {
            events.add(event(attacker, "闪避", "落空", defender.hp));
            return;
        }
        boolean crit = RANDOM.nextDouble() < attacker.crit;
        double base = 2 + attacker.strength * 1.2;
        if (attacker.weapon != null) {
            double weaponDamage = attacker.weapon.damage
                    * (1 + attacker.weaponStar * 0.2)
                    * (1 + Math.max(0, attacker.weaponLevel - 1) * 0.15);
            if ("tornado".equals(attacker.weapon.code)) weaponDamage *= 1.2;
            if ("meteor".equals(attacker.weapon.code)) weaponDamage *= 1.2;
            if (attacker.skills.containsKey("weaponPro")) weaponDamage *= 1.2;
            base += weaponDamage;
        } else if (attacker.skills.containsKey("barePro")) {
            base *= 1.2;
        }
        if (crit) base *= 1.5;
        int damage = Math.max(1, Math.round((float) base));
        if (defender.guardLeft > 0 && RANDOM.nextDouble() < 0.5) {
            defender.guardLeft--;
            damage = Math.max(1, damage / 2);
            events.add(event(defender, "格挡", "伤害减半", defender.hp));
        }
        if (defender.reduce > 0) {
            damage = Math.max(1, (int) Math.round(damage * (1 - defender.reduce)));
        }
        defender.hp = Math.max(0, defender.hp - damage);
        events.add(event(attacker, crit ? "暴击" : (combo ? "连击" : "普攻"),
                "伤害 " + damage, defender.hp));

        if (attacker.skills.containsKey("sixth") && defender.hp > 0 && RANDOM.nextDouble() < 0.3) {
            int back = Math.max(1, Math.round(defender.strength * 0.8f));
            attacker.hp = Math.max(0, attacker.hp - back);
            events.add(event(defender, "反击", "伤害 " + back, attacker.hp));
        }
        if (defender.skills.containsKey("reflect") && defender.hp > 0 && !defender.reflected) {
            defender.reflected = true;
            attacker.hp = Math.max(0, attacker.hp - damage);
            events.add(event(defender, "大海无量", "反弹 " + damage, attacker.hp));
        }
        if (attacker.weapon != null && "scratch".equals(attacker.weapon.code)
                && RANDOM.nextBoolean() && defender.bleedRounds == 0) {
            defender.bleedRounds = 6;
        }
    }

    private static void applyBleed(Fighter f, List<Map<String, Object>> events) {
        if (f.bleedRounds > 0 && f.hp > 0) {
            f.bleedRounds--;
            f.hp = Math.max(0, f.hp - 5);
            events.add(event(f, "企鹅挠痒", "持续伤害 5", f.hp));
        }
    }

    private static Map<String, Object> event(Fighter actor, String action, String detail, int hpLeft) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("actor", actor.name);
        m.put("action", action);
        m.put("detail", detail);
        m.put("hpLeft", hpLeft);
        return m;
    }

    /** 供 PvE 生成对手快照：按等级线性成长，保证可成长但不会碾压。 */
    public static Fighter dungeonFoe(String name, int level, int seed) {
        Random r = new Random(seed);
        int life = 60 + level * 3;
        int str = 4 + level + r.nextInt(2);
        int agi = 4 + level + r.nextInt(2);
        int spd = 4 + level + r.nextInt(2);
        Map<String, Integer> skills = new LinkedHashMap<>();
        if (level >= 5) skills.put("tough", 1);
        PetCatalog.Item weapon = level >= 8 ? PetCatalog.weapon("pan") : PetCatalog.weapon("brick");
        Map<String, Object> d = PetRules.derived(life, str, agi, spd, skills, null);
        return new Fighter(name, ((Number) d.get("life")).intValue(),
                ((Number) d.get("strength")).intValue(), ((Number) d.get("agility")).intValue(),
                ((Number) d.get("speed")).intValue(),
                ((Number) d.get("dodge")).doubleValue(), ((Number) d.get("crit")).doubleValue(),
                ((Number) d.get("combo")).doubleValue(), ((Number) d.get("damageReduce")).doubleValue(),
                ((Number) d.get("attacks")).intValue(), weapon, level / 10, skills);
    }
}
