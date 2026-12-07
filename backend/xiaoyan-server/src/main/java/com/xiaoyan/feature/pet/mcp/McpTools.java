package com.xiaoyan.feature.pet.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.pet.domain.PetCatalog;
import com.xiaoyan.feature.pet.service.PetService;
import org.springframework.stereotype.Component;

import java.util.*;

/** 8 个白名单工具：仅调用 PetService，不允许直改属性/经验/排名/随机种子。 */
@Component
public class McpTools {

    private final PetService pets;
    private final ObjectMapper json;
    private final McpGuard guard;

    public McpTools(PetService pets, ObjectMapper json, McpGuard guard) {
        this.pets = pets;
        this.json = json;
        this.guard = guard;
    }

    private static Map<String, Object> schema(String required, String... fields) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("type", "object");
        Map<String, Object> props = new LinkedHashMap<>();
        for (String f : fields) {
            Map<String, Object> p = new LinkedHashMap<>();
            if (f.startsWith("project:")) {
                p.put("type", "string");
                p.put("enum", Arrays.asList("dummy", "dungeon", "dungeon_1", "dungeon_2", "dungeon_3", "meditate"));
            } else if (f.startsWith("mode:")) {
                p.put("type", "string");
                p.put("enum", Arrays.asList("pve", "pvp"));
            } else if (f.startsWith("status:")) {
                p.put("type", "string");
                p.put("enum", Arrays.asList("RUNNING", "DONE", "SUPERSEDED"));
            } else if (f.contains("Ids")) {
                p.put("type", "array");
                p.put("items", Collections.singletonMap("type", "string"));
            } else if (f.endsWith(":integer")) {
                p.put("type", "integer");
            } else if (f.startsWith("targetJson") || f.startsWith("progressJson")) {
                p.put("type", "object");
            } else {
                p.put("type", "string");
            }
            props.put(f.replaceAll(".*:", ""), p);
        }
        root.put("properties", props);
        if (required != null && !required.isEmpty()) {
            root.put("required", Arrays.asList(required.split(",")));
        }
        root.put("additionalProperties", false);
        return root;
    }

    /** tools/list 返回的标准描述。 */
    public List<Map<String, Object>> describe() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(tool("get_state", "读取宠物状态、体力、可选历练与对手", schema("", "")));
        list.add(tool("train", "执行一次历练", schema("project,idempotencyKey",
                "project:enum", "dungeonCode", "idempotencyKey")));
        list.add(tool("configure", "调整已拥有的武器/技能搭配", schema("weaponIds,skillIds,idempotencyKey",
                "weaponIds", "skillIds", "idempotencyKey")));
        list.add(tool("challenge", "发起副本或擂台挑战；只返回 battleId 和 readyAt，过程与结果都要用 get_battle 获取",
                schema("mode,idempotencyKey", "mode:enum", "dungeonCode", "targetPetId:integer", "idempotencyKey")));
        list.add(tool("play_battle", "一口气打完并结算一场战斗，直接返回全程中文战况 narration、胜负与奖励。对话式 AI（豆包/千问）用这个：开战后不要空等、不要反复轮询",
                schema("mode,idempotencyKey", "mode:enum", "dungeonCode", "targetPetId:integer", "idempotencyKey")));
        list.add(tool("get_battle", "查询战斗：未结算返回 newNarration 过程播报，请逐条讲给用户；结算后才返回结果。传 afterRound 可跳过已讲过的回合。仅支持持续工作的 agent 模式使用",
                schema("", "battleId:integer", "afterRound:integer")));
        list.add(tool("rest", "休息并回满体力", schema("idempotencyKey", "idempotencyKey")));
        list.add(tool("get_report", "读取已结算战报", schema("", "battleId:integer")));
        list.add(tool("set_goal", "回写主人任务摘要与进度", schema("goalText,idempotencyKey",
                "goalText", "targetJson", "status:enum", "taskId:integer", "progressJson", "idempotencyKey")));
        return list;
    }

    private Map<String, Object> tool(String name, String desc, Map<String, Object> inputSchema) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("description", desc);
        m.put("inputSchema", inputSchema);
        return m;
    }

    /** 执行工具；返回 JSON 字符串（由调用方放进 content[0].text）。 */
    public Map<String, Object> call(Long petId, String name, Map<String, Object> args) {
        pets.require(petId);
        switch (name) {
            case "get_state": {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("pet", pets.summary(petId));
                out.put("attributes", pets.attributes(petId));
                out.put("weapons", pets.skills(petId).get("weapons"));
                out.put("skills", pets.skills(petId).get("skills"));
                out.put("availableProjects", PetCatalog.availableProjects(pets.summary(petId).get("level") == null
                        ? 1 : ((Number) pets.summary(petId).get("level")).intValue()));
                out.put("availableDungeons", PetCatalog.availableProjects(1));
                out.put("topOpponents", pets.rankings("power").get("list"));
                out.put("myRank", pets.rankings("power"));
                out.put("currentTask", pets.tasks(petId).get("current"));
                Map<String, Object> dailyLeft = new LinkedHashMap<>();
                dailyLeft.put("train", guard.leftToday(petId, "train", 10));
                dailyLeft.put("challenge", guard.leftToday(petId, "challenge", 10));
                dailyLeft.put("rest", guard.leftToday(petId, "rest", 3));
                out.put("dailyLeft", dailyLeft);
                return out;
            }
            case "train": {
                require(args, "project");
                // 次数用尽不拒绝：只取消经验，装备掉落照常
                boolean expAllowed = guard.withinDailyLimit(petId, "train", 10);
                Map<String, Object> out = pets.train(petId, str(args.get("project")),
                        str(args.get("dungeonCode")), expAllowed);
                guard.countDaily(petId, "train");
                return out;
            }
            case "configure": {
                require(args, "weaponIds", "skillIds");
                return pets.configure(petId, strings(args.get("weaponIds")), strings(args.get("skillIds")));
            }
            case "challenge": {
                require(args, "mode");
                String mode = str(args.get("mode"));
                String target = str(args.get("targetPetId"));
                // 挑战次数与历练次数是两个独立计数；即便用尽也允许继续挑战，只是没有经验
                boolean expAllowed = guard.withinDailyLimit(petId, "challenge", 10);
                if ("pvp".equalsIgnoreCase(mode) && target != null) {
                    expAllowed = expAllowed && guard.withinDailyLimit(petId, "challenge_pvp:" + target, 3);
                }
                Map<String, Object> out = pets.challenge(petId, mode, str(args.get("dungeonCode")),
                        args.get("targetPetId") == null ? null : ((Number) args.get("targetPetId")).longValue(),
                        expAllowed);
                // 若已有未结算战斗，challenge 只返回等待信息，不能重复扣次数
                if (Boolean.TRUE.equals(out.get("startedNow"))) {
                    guard.countDaily(petId, "challenge");
                    if ("pvp".equalsIgnoreCase(mode) && target != null) {
                        guard.countDaily(petId, "challenge_pvp:" + target);
                    }
                }
                return out;
            }
            case "play_battle": {
                require(args, "mode");
                String mode = str(args.get("mode"));
                String target = str(args.get("targetPetId"));
                boolean expAllowed = guard.withinDailyLimit(petId, "challenge", 10);
                if ("pvp".equalsIgnoreCase(mode) && target != null) {
                    expAllowed = expAllowed && guard.withinDailyLimit(petId, "challenge_pvp:" + target, 3);
                }
                Map<String, Object> out = pets.playBattle(petId, mode, str(args.get("dungeonCode")),
                        args.get("targetPetId") == null ? null : ((Number) args.get("targetPetId")).longValue(),
                        expAllowed);
                if (Boolean.TRUE.equals(out.get("startedNow"))) {
                    guard.countDaily(petId, "challenge");
                    if ("pvp".equalsIgnoreCase(mode) && target != null) {
                        guard.countDaily(petId, "challenge_pvp:" + target);
                    }
                }
                return out;
            }
            case "get_battle": {
                return pets.getBattle(petId, args.get("battleId") == null
                                ? null : ((Number) args.get("battleId")).longValue(),
                        args.get("afterRound") == null ? 0 : ((Number) args.get("afterRound")).intValue());
            }
            case "rest": {
                guard.dailyLimit(petId, "rest", 3);
                Map<String, Object> out = pets.rest(petId);
                guard.countDaily(petId, "rest");
                return out;
            }
            case "get_report": {
                if (args.get("battleId") == null) return pets.battles(petId, "ALL", 20);
                return pets.battleDetail(petId, ((Number) args.get("battleId")).longValue());
            }
            case "set_goal": {
                require(args, "goalText");
                return pets.setGoal(petId, str(args.get("goalText")),
                        args.get("targetJson") == null ? null : safeJson(args.get("targetJson")),
                        str(args.get("status")),
                        args.get("taskId") == null ? null : ((Number) args.get("taskId")).longValue(),
                        args.get("progressJson") == null ? null : safeJson(args.get("progressJson")));
            }
            default:
                throw McpErrors.fail(McpErrors.ILLEGAL, "未知工具");
        }
    }

    private String safeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception e) {
            return null;
        }
    }

    private static void require(Map<String, Object> args, String... keys) {
        for (String key : keys) {
            if (args.get(key) == null) throw McpErrors.fail(McpErrors.ILLEGAL, "缺少参数 " + key);
        }
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static List<String> strings(Object value) {
        List<String> out = new ArrayList<>();
        if (value instanceof List) {
            for (Object o : (List<?>) value) out.add(String.valueOf(o));
        }
        return out;
    }
}
