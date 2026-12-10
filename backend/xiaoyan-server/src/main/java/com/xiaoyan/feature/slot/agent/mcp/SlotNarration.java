package com.xiaoyan.feature.slot.agent.mcp;

import com.xiaoyan.feature.slot.config.SlotConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务端生成中文战况。只转述已发生的结果与公开赔率/倍率，
 * 不写任何中奖概率、权重、随机种子或工具名。
 */
public final class SlotNarration {

    private static final Map<String, String> SYMBOLS = new LinkedHashMap<>();
    private static final Map<String, String> SIZES = new LinkedHashMap<>();

    static {
        SYMBOLS.put("apple", "苹果");
        SYMBOLS.put("orange", "橘子");
        SYMBOLS.put("grape", "葡萄");
        SYMBOLS.put("bell", "铃铛");
        SYMBOLS.put("watermelon", "西瓜");
        SYMBOLS.put("star", "双星");
        SYMBOLS.put("seven", "77");
        SYMBOLS.put("bar", "BAR");
        SYMBOLS.put("lucky", "幸运格");
        SIZES.put("small", "小格");
        SIZES.put("big", "大格");
        SIZES.put("lucky", "幸运格");
    }

    private SlotNarration() {
    }

    /** 一轮跑灯的中文叙述。 */
    @SuppressWarnings("unchecked")
    public static String round(SlotConfig cfg, Object rawRound, int index) {
        Map<String, Object> r = (Map<String, Object>) rawRound;
        String symbol = name(String.valueOf(r.get("stopSymbol")));
        String size = SIZES.getOrDefault(String.valueOf(r.get("size")), "格子");
        Object odds = r.get("odds");
        int bet = intOf(r.get("bet"));
        int roundWin = intOf(r.get("roundWin"));
        String prefix = "第 " + index + " 轮：";

        if ("lucky".equals(String.valueOf(r.get("size")))) {
            Object special = r.get("special");
            if (special != null && !String.valueOf(special).isEmpty()) {
                String id = String.valueOf(special);
                String name = specialName(cfg, id);
                // specialWin 按总押注 × 倍率计算；倍率取配置表里的公开值，不反推任何概率。
                int mult = specialMult(cfg, id);
                return prefix + "叮！幸运格触发【" + name + "】，倍率 " + mult
                        + " 倍，这一轮赢得 " + roundWin + " 分。";
            }
            return prefix + "哎呀，幸运格这回把分吃掉了，本轮无奖。";
        }
        if (roundWin > 0) {
            return prefix + "跑灯停在【" + symbol + "·" + size + "】，押了 " + bet
                    + " 分，赔率 " + odds + " 倍，这一轮赢得 " + roundWin + " 分。";
        }
        return prefix + "跑灯停在【" + symbol + "·" + size + "】，这一门没有押分，本轮无奖。";
    }

    /** 送灯播报；次数为 0 时不讲。 */
    public static String freeSpins(int count) {
        return count > 0 ? "手气不错，送你 " + count + " 次免费跑灯，保留原押注再跑。" : null;
    }

    /** 跑灯收尾：讲清待落袋状态，不谈概率。 */
    public static String settle(int canDoubleBase) {
        return canDoubleBase > 0
                ? "本轮共派彩 " + canDoubleBase + " 分，暂存在待落袋；可以猜大小，也可以收手落袋。"
                : "本轮没有可落的积分，下一局再来。";
    }

    /** 比倍结果。 */
    public static String doubleText(int number, String guess, boolean win, int stake,
                                boolean canContinue, int settled) {
        String side = "big".equals(guess) ? "大" : "小";
        String text = "开出的数字是 " + number + "，你猜" + side + "，";
        if (!win) {
            return text + "猜错了，本金 " + stake + " 分清零。";
        }
        if (canContinue) {
            return text + "猜中了！本金翻倍到 " + stake + " 分，还能继续猜。";
        }
        return text + "猜中了！达到连猜上限，已自动落袋 " + settled + " 分。";
    }

    /** 收手落袋。 */
    public static String cashout(int settled) {
        return "落袋为安，" + settled + " 分已到账。";
    }

    /** 救济金。 */
    public static String relief(int granted) {
        return "积分已用完，领到了每日救济金 " + granted + " 分；这个救济金和主人页面领取的是同一份，每天只有一次。";
    }

    /** 把一轮轮叙述拼成完整战况，AI 必须逐句讲给主人。 */
    public static List<String> spin(SlotConfig cfg, Map<String, Object> result) {
        List<String> out = new ArrayList<>();
        Object rounds = result.get("rounds");
        if (rounds instanceof List) {
            List<?> list = (List<?>) rounds;
            for (int i = 0; i < list.size(); i++) {
                out.add(round(cfg, list.get(i), i + 1));
            }
        }
        String free = freeSpins(intOf(result.get("freeSpins")));
        if (free != null) {
            // 送灯属于本次 spin 的后续轮次，放在付费轮之后讲更顺口。
            out.add(Math.min(1, out.size()), free);
        }
        out.add(settle(intOf(result.get("doubleBase"))));
        return out;
    }

    private static int intOf(Object value) {
        if (value instanceof Number) return ((Number) value).intValue();
        try {
            return value == null ? 0 : Integer.parseInt(String.valueOf(value));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String name(String symbol) {
        return SYMBOLS.getOrDefault(symbol, symbol);
    }

    private static String specialName(SlotConfig cfg, String id) {
        if (cfg != null && cfg.specials != null) {
            for (SlotConfig.Special special : cfg.specials) {
                if (special != null && id.equals(special.id)) return special.name;
            }
        }
        return "特殊奖";
    }

    private static int specialMult(SlotConfig cfg, String id) {
        if (cfg != null && cfg.specials != null) {
            for (SlotConfig.Special special : cfg.specials) {
                if (special != null && id.equals(special.id)) return special.mult;
            }
        }
        return 0;
    }
}
