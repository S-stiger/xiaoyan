package com.xiaoyan.feature.slot.agent.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.slot.SlotMachineService;
import com.xiaoyan.feature.slot.agent.mcp.SlotSessionStore.SlotStats;
import com.xiaoyan.feature.slot.config.SlotConfig;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 老虎机 MCP 的 7 个白名单工具。业务全部委托 SlotMachineService，
 * 本类只做参数校验、中文叙述与会话内统计；概率/权重/随机种子一律不产出。
 */
@Component
public class SlotMcpTools {

    /** 8 门固定符号，和前端押分面板逐条一致，每门 0~9 整数。 */
    private static final List<String> SYMBOLS = Arrays.asList(
            "apple", "orange", "grape", "bell", "watermelon", "star", "seven", "bar");
    private static final int MAX_PER_SYMBOL = 9;
    /** 只读工具不做幂等缓存，否则 get_state/get_report 会被永久缓存住。 */
    public static final List<String> READ_TOOLS = Arrays.asList("get_state", "get_rules", "get_report");

    private final SlotMachineService game;
    private final SlotSessionStore sessions;
    private final ObjectMapper json;

    public SlotMcpTools(SlotMachineService game, SlotSessionStore sessions, ObjectMapper json) {
        this.game = game;
        this.sessions = sessions;
        this.json = json;
    }

    public List<Map<String, Object>> describe() {
        List<Map<String, Object>> tools = new ArrayList<>();
        tools.add(tool("get_state", "读取当前积分、待落袋本金与救济金状态（只读）", schema("")));
        tools.add(tool("get_rules", "读取公开玩法、8 门符号、赔率与奖项倍率（只读，不含任何中奖概率）", schema("")));
        tools.add(tool("spin", "押注跑灯：每门 0~9 整数，总押注不超过当前积分；结果由服务器生成",
                schema("idempotencyKey,bets", "idempotencyKey:string", "bets:object")));
        tools.add(tool("double", "对待落袋本金猜大小；本金与结果由服务器决定",
                schema("idempotencyKey,guess", "idempotencyKey:string", "guess:small|big")));
        tools.add(tool("cashout", "收手落袋，把待落袋本金加回积分",
                schema("idempotencyKey", "idempotencyKey:string")));
        tools.add(tool("relief", "积分不足且当日未领时领取救济金；与主人页面同一份", schema("")));
        tools.add(tool("get_report", "本次托管会话的战绩与本场净流入（只读）", schema("")));
        return tools;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> call(Long userId, String tokenHash, String name, Map<String, Object> args) {
        Map<String, Object> a = args == null ? new LinkedHashMap<String, Object>() : args;
        if ("get_state".equals(name)) return state(userId);
        if ("get_rules".equals(name)) return rules();
        if ("spin".equals(name)) return spin(userId, tokenHash, a);
        if ("double".equals(name)) return doubleBet(userId, tokenHash, a);
        if ("cashout".equals(name)) return cashout(userId, tokenHash, a);
        if ("relief".equals(name)) return relief(userId, tokenHash, a);
        if ("get_report".equals(name)) return report(userId, tokenHash);
        throw SlotMcpErrors.fail(SlotMcpErrors.ILLEGAL, "未开放的工具：" + name);
    }

    // ---------- 只读工具 ----------

    private Map<String, Object> state(Long userId) {
        Map<String, Object> account = new LinkedHashMap<>(game.account(userId));
        // 只保留账户状态字段，杜绝配置对象被透传（配置里有权重字段）。
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("points", account.get("points"));
        out.put("reliefAvailable", account.get("reliefAvailable"));
        out.put("dailyReliefUsed", account.get("dailyReliefUsed"));
        out.put("doublePending", account.get("doublePending"));
        out.put("doubleStake", account.get("doubleStake"));
        out.put("configVersion", account.get("configVersion"));
        return out;
    }

    /** 公开玩法：赔率/倍率可以给，概率/权重/随机数一律不给。 */
    private Map<String, Object> rules() {
        SlotConfig cfg = game.config();
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> symbols = new LinkedHashMap<>();
        for (String sym : SYMBOLS) {
            SlotConfig.Odds o = cfg.odds.get(sym);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", symbolName(sym));
            item.put("smallOdds", o == null ? 0 : o.small);
            item.put("bigOdds", o == null ? 0 : o.big);
            symbols.put(sym, item);
        }
        out.put("symbols", symbols);
        out.put("betRule", "8 门固定符号，每门 0~9 整数，总押注至少 1 且不超过当前积分；没有总押注上限");
        out.put("maxPerSymbol", MAX_PER_SYMBOL);

        List<Map<String, Object>> awards = new ArrayList<>();
        if (cfg.specials != null) {
            for (SlotConfig.Special special : cfg.specials) {
                if (special == null || "eaten".equals(special.id)) continue;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("name", special.name);
                item.put("mult", special.mult);
                awards.add(item);
            }
        }
        out.put("awards", awards);
        out.put("lucky", "停到幸运格时，可能触发上面的奖项，也可能被吃掉；能中什么与倍率如上，机会大小不在规则内");

        SlotConfig.DoubleRule dr = cfg.doubleRule;
        Map<String, Object> doubleRule = new LinkedHashMap<>();
        doubleRule.put("smallMax", dr.smallMax);
        doubleRule.put("bigMin", dr.bigMin);
        doubleRule.put("bigMax", dr.bigMax);
        doubleRule.put("maxRounds", dr.maxRounds);
        doubleRule.put("rule", "猜中本金翻倍可继续，猜错本金清零；本轮开的数字会告诉你");
        out.put("doubleRule", doubleRule);
        out.put("relief", "积分不足且当天未领时可领一次，和主人页面共用");
        return out;
    }

    private Map<String, Object> report(Long userId, String tokenHash) {
        Map<String, Object> out = new LinkedHashMap<>(sessions.report(tokenHash));
        out.put("points", game.account(userId).get("points"));
        return out;
    }

    // ---------- 写工具 ----------

    private Map<String, Object> spin(Long userId, String tokenHash, Map<String, Object> args) {
        String idem = idempotencyKey(args);
        Map<String, Integer> bets = parseBets(args.get("bets"));
        int total = 0;
        for (int value : bets.values()) total += value;
        if (total < 1) throw SlotMcpErrors.fail(SlotMcpErrors.ILLEGAL, "请先押分，总押注至少 1 分");

        Map<String, Object> raw = game.spin(userId, idem, bets);
        sessions.stats(tokenHash).recordSpin(total, intOf(raw.get("reward")));
        SlotConfig cfg = game.config();
        // 服务端 rounds 是 Java 对象列表，先走 Jackson 转成纯 Map 再生成中文战况。
        Map<String, Object> out = json.convertValue(raw, Map.class);
        out.put("narration", SlotNarration.spin(cfg, out));
        return out;
    }

    private Map<String, Object> doubleBet(Long userId, String tokenHash, Map<String, Object> args) {
        idempotencyKey(args);
        String guess = String.valueOf(args.get("guess"));
        Map<String, Object> raw = game.playDouble(userId, guess);
        SlotStats stats = sessions.stats(tokenHash);
        stats.recordDouble();
        int settled = intOf(raw.get("settled"));
        if (settled > 0) stats.recordCashout(settled);
        Map<String, Object> out = new LinkedHashMap<>(raw);
        out.put("narration", SlotNarration.doubleText(intOf(raw.get("number")), guess,
                Boolean.TRUE.equals(raw.get("win")), intOf(raw.get("stake")),
                Boolean.TRUE.equals(raw.get("canDouble")), settled));
        return out;
    }

    private Map<String, Object> cashout(Long userId, String tokenHash, Map<String, Object> args) {
        idempotencyKey(args);
        Map<String, Object> raw = game.cashout(userId);
        int settled = intOf(raw.get("settled"));
        sessions.stats(tokenHash).recordCashout(settled);
        Map<String, Object> out = new LinkedHashMap<>(raw);
        out.put("narration", SlotNarration.cashout(settled));
        return out;
    }

    private Map<String, Object> relief(Long userId, String tokenHash, Map<String, Object> args) {
        Map<String, Object> raw = game.relief(userId);
        int granted = intOf(raw.get("granted"));
        sessions.stats(tokenHash).recordRelief(granted);
        Map<String, Object> out = new LinkedHashMap<>(raw);
        out.put("narration", SlotNarration.relief(granted));
        return out;
    }

    // ---------- 参数校验：与页面押分规则逐条一致 ----------

    @SuppressWarnings("unchecked")
    private Map<String, Integer> parseBets(Object raw) {
        Map<String, Object> source;
        if (raw instanceof Map) {
            source = (Map<String, Object>) raw;
        } else {
            try {
                source = json.convertValue(raw, Map.class);
            } catch (Exception e) {
                source = null;
            }
        }
        if (source == null || source.isEmpty()) {
            throw SlotMcpErrors.fail(SlotMcpErrors.ILLEGAL, "押分格式不对，请按 8 门符号给分");
        }
        Map<String, Integer> bets = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String sym = entry.getKey();
            if (!SYMBOLS.contains(sym)) {
                throw SlotMcpErrors.fail(SlotMcpErrors.ILLEGAL, "没有这一门：" + sym + "，请用规则里的 8 个符号");
            }
            Object value = entry.getValue();
            if (!(value instanceof Integer)) {
                throw SlotMcpErrors.fail(SlotMcpErrors.ILLEGAL, "每门押分必须是 0~9 的整数");
            }
            int bet = (Integer) value;
            if (bet < 0 || bet > MAX_PER_SYMBOL) {
                throw SlotMcpErrors.fail(SlotMcpErrors.ILLEGAL, "每门最多押 9 分，不能为负");
            }
            if (bet > 0) bets.put(sym, bet);
        }
        return bets;
    }

    private static String idempotencyKey(Map<String, Object> args) {
        Object value = args.get("idempotencyKey");
        String key = value == null ? "" : String.valueOf(value).trim();
        if (key.isEmpty()) {
            throw SlotMcpErrors.fail(SlotMcpErrors.ILLEGAL, "写操作必须带 idempotencyKey");
        }
        return key;
    }

    private static int intOf(Object value) {
        if (value instanceof Number) return ((Number) value).intValue();
        try {
            return value == null ? 0 : Integer.parseInt(String.valueOf(value));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String symbolName(String sym) {
        if ("watermelon".equals(sym)) return "西瓜";
        if ("orange".equals(sym)) return "橘子";
        if ("grape".equals(sym)) return "葡萄";
        if ("bell".equals(sym)) return "铃铛";
        if ("star".equals(sym)) return "双星";
        if ("seven".equals(sym)) return "77";
        if ("bar".equals(sym)) return "BAR";
        if ("apple".equals(sym)) return "苹果";
        return sym;
    }

    // ---------- JSON-RPC schema ----------

    private static Map<String, Object> tool(String name, String description, Map<String, Object> schema) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", name);
        out.put("description", description);
        out.put("inputSchema", schema);
        return out;
    }

    private static Map<String, Object> schema(String required, String... fields) {
        Map<String, Object> properties = new LinkedHashMap<>();
        if (fields != null) {
            for (String field : fields) {
                int colon = field.indexOf(':');
                String key = field.substring(0, colon);
                String type = field.substring(colon + 1);
                Map<String, Object> value = new LinkedHashMap<>();
                if ("bets".equals(key)) {
                    value.put("type", "object");
                    value.put("description", "8 门符号到 0~9 整数的映射，至少押 1 分，总押注不超过余额");
                    Map<String, Object> additional = new LinkedHashMap<>();
                    additional.put("type", "integer");
                    value.put("additionalProperties", additional);
                } else if ("guess".equals(key)) {
                    value.put("type", "string");
                    value.put("enum", Arrays.asList("small", "big"));
                } else {
                    value.put("type", "string");
                }
                properties.put(key, value);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "object");
        out.put("properties", properties);
        out.put("required", required == null || required.isEmpty()
                ? new ArrayList<String>() : Arrays.asList(required.split(",")));
        out.put("additionalProperties", false);
        return out;
    }
}
