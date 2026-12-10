package com.xiaoyan.feature.pet.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.common.BusinessException;
import com.xiaoyan.feature.pet.domain.BattleEngine;
import com.xiaoyan.feature.pet.domain.PetCatalog;
import com.xiaoyan.feature.pet.domain.PetLoot;
import com.xiaoyan.feature.pet.domain.PetRules;
import com.xiaoyan.feature.pet.entity.*;
import com.xiaoyan.feature.pet.link.AgentLinkService;
import com.xiaoyan.feature.pet.mapper.PetMapper;
import com.xiaoyan.feature.pet.mapper.PetWritableMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/** 宠物业务：创建、成长、战斗、任务、展示、连接管理。 */
@Service
public class PetService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int CODE_NOT_FOUND = 40002;
    private static final int CODE_STAMINA = 40003;
    private static final int CODE_LIMIT = 40004;
    private static final int CODE_TARGET = 40005;
    private static final int CODE_ILLEGAL = 40006;

    private final ObjectMapper json;
    private final PetMapper pets;
    private final PetWritableMapper.Attributes attributes;
    private final PetWritableMapper.Weapons weapons;
    private final PetWritableMapper.Skills skills;
    private final PetWritableMapper.Battles battles;
    private final PetWritableMapper.Trainings trainings;
    private final PetWritableMapper.Tasks tasks;
    private final PetWritableMapper.AgentKeys agentKeys;
    private final PetWritableMapper.Ranking ranking;
    private final PetWritableMapper.Events events;
    private final AgentLinkService links;
    private final com.xiaoyan.feature.pet.mcp.McpSessionStore sessions;
    private final DailyQuestService dailyQuests;
    private final int battleDurationSeconds;
    private final int battlePollSeconds;

    public PetService(ObjectMapper json, PetMapper pets,
                      PetWritableMapper.Attributes attributes,
                      PetWritableMapper.Weapons weapons,
                      PetWritableMapper.Skills skills,
                      PetWritableMapper.Battles battles,
                      PetWritableMapper.Trainings trainings,
                      PetWritableMapper.Tasks tasks,
                      PetWritableMapper.AgentKeys agentKeys,
                      PetWritableMapper.Ranking ranking,
                      PetWritableMapper.Events events,
                      AgentLinkService links,
                      com.xiaoyan.feature.pet.mcp.McpSessionStore sessions,
                      DailyQuestService dailyQuests,
                      @Value("${xiaoyan.pet.battle-duration-seconds:45}") int battleDurationSeconds,
                      @Value("${xiaoyan.pet.battle-poll-seconds:10}") int battlePollSeconds) {
        this.json = json;
        this.pets = pets;
        this.attributes = attributes;
        this.weapons = weapons;
        this.skills = skills;
        this.battles = battles;
        this.trainings = trainings;
        this.tasks = tasks;
        this.agentKeys = agentKeys;
        this.ranking = ranking;
        this.events = events;
        this.links = links;
        this.sessions = sessions;
        this.dailyQuests = dailyQuests;
        this.battleDurationSeconds = Math.max(0, battleDurationSeconds);
        this.battlePollSeconds = Math.max(1, battlePollSeconds);
    }

    // ---------- 查询 ----------

    public Long petIdOf(Long ownerId) {
        return pets.findIdByOwner(ownerId);
    }

    public Pet require(Long petId) {
        Pet pet = pets.selectById(petId);
        if (pet == null) throw new BusinessException(CODE_NOT_FOUND, "宠物不存在");
        return pet;
    }

    public Map<String, Object> summary(Long petId) {
        Pet pet = require(petId);
        refreshStamina(pet);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", pet.getId());
        m.put("name", pet.getName());
        m.put("species", pet.getSpecies());
        m.put("level", pet.getLevel());
        m.put("exp", pet.getExp());
        m.put("expNext", PetRules.expToNext(pet.getLevel()));
        m.put("title", pet.getTitle());
        m.put("power", powerOf(petId));
        m.put("stamina", pet.getStamina());
        m.put("staminaMax", 100);
        m.put("points", pet.getPoints());
        m.put("wins", pet.getWins());
        m.put("losses", pet.getLosses());
        m.put("aiStatus", aiStatus(petId));
        m.put("currentTask", currentTask(petId));
        m.put("staminaRecoverAt", "");
        m.put("battlePacing", battlePacing());
        PetBattleLog active = battles.active(petId);
        m.put("currentBattle", active == null ? null : pendingBrief(active));
        m.put("dailyQuests", dailyQuests.today(petId));
        return m;
    }

    /** 单场战斗节奏：开始后至少等待 durationSeconds 才能结算；AI 建议每 pollSeconds 查询一次。 */
    private Map<String, Object> battlePacing() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("durationSeconds", battleDurationSeconds);
        m.put("pollSeconds", battlePollSeconds);
        return m;
    }

    /** 未结算战斗的公开摘要：按时间解锁中文战况，但不泄露胜负与奖励。 */
    private Map<String, Object> pendingBrief(PetBattleLog b) {
        return pendingBrief(b, 0);
    }

    /**
     * @param afterRound 上次已读到的回合号；newNarration 只给之后的回合，避免 AI 重复转述。
     */
    private Map<String, Object> pendingBrief(PetBattleLog b, int afterRound) {
        LocalDateTime now = LocalDateTime.now();
        long elapsed = b.getStartedAt() == null ? 0 : Duration.between(b.getStartedAt(), now).getSeconds();
        int progress = battleDurationSeconds <= 0 ? 100
                : (int) Math.max(0, Math.min(100, elapsed * 100 / battleDurationSeconds));
        List<?> lockedRounds = lockedRounds(b);
        int visible = visibleRoundCount(b, lockedRounds);
        List<Object> visibleRounds = new ArrayList<>();
        for (int i = 0; i < visible && i < lockedRounds.size(); i++) {
            visibleRounds.add(lockedRounds.get(i));
        }
        List<String> narration = new ArrayList<>();
        List<String> newNarration = new ArrayList<>();
        for (Object r : visibleRounds) {
            String line = narrateRound(r);
            if (line.isEmpty()) continue;
            narration.add(line);
            if (roundNumber(r) > afterRound) newNarration.add(line);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("battleId", b.getId());
        m.put("status", "FINISHED".equals(b.getStatus()) ? "FINISHED" : "RUNNING");
        m.put("mode", b.getMode());
        m.put("opponent", b.getOpponentName());
        m.put("progress", progress);
        m.put("readyAt", b.getReadyAt() == null ? null : b.getReadyAt().toString());
        m.put("nextPollAt", now.plusSeconds(battlePollSeconds).toString());
        m.put("roundCount", lockedRounds.size());
        m.put("lastRound", visible);
        m.put("visibleRounds", visibleRounds);
        m.put("narration", narration);
        m.put("newNarration", newNarration);
        m.put("message", "把 newNarration 逐条讲给用户；未结算前不要透露胜负或奖励");
        return m;
    }

    /** 开战时锁定的回合快照；结算后从 rounds_json 读，保证战报与过程一致。 */
    private List<?> lockedRounds(PetBattleLog b) {
        Object raw = parse(b.getPendingJson());
        if (raw instanceof Map) {
            Object rounds = ((Map<?, ?>) raw).get("rounds");
            if (rounds instanceof List) return (List<?>) rounds;
        }
        Object settled = parse(b.getRoundsJson());
        return settled instanceof List ? (List<?>) settled : new ArrayList<>();
    }

    /** 回合按开战到 readyAt 的时间轴逐条解锁；最后一回合等到 readyAt 才给，避免提前看出胜负。 */
    private int visibleRoundCount(PetBattleLog b, List<?> rounds) {
        int total = rounds.size();
        if (total <= 0) return 0;
        if (b.getStartedAt() == null || b.getReadyAt() == null) return total;
        long window = Duration.between(b.getStartedAt(), b.getReadyAt()).toMillis();
        if (window <= 0) return total;
        long elapsed = Duration.between(b.getStartedAt(), LocalDateTime.now()).toMillis();
        if (elapsed >= window) return total;
        return Math.max(0, Math.min(total - 1, (int) (elapsed * total / window)));
    }

    private static int roundNumber(Object round) {
        if (round instanceof Map) {
            Object n = ((Map<?, ?>) round).get("round");
            if (n instanceof Number) return ((Number) n).intValue();
        }
        return 0;
    }

    /** 把服务端回合数据拼成中文战况短句，AI 只需照着转述，不用自行编造数值。 */
    private String narrateRound(Object round) {
        if (!(round instanceof Map)) return "";
        Map<?, ?> r = (Map<?, ?>) round;
        StringBuilder line = new StringBuilder("第 ").append(roundNumber(r)).append(" 回合：");
        Object rawEvents = r.get("events");
        if (!(rawEvents instanceof List) || ((List<?>) rawEvents).isEmpty()) {
            return line.append("双方对峙。").toString();
        }
        for (Object o : (List<?>) rawEvents) {
            if (!(o instanceof Map)) continue;
            Map<?, ?> e = (Map<?, ?>) o;
            String actor = e.get("actor") == null ? "" : String.valueOf(e.get("actor"));
            String action = e.get("action") == null ? "" : String.valueOf(e.get("action"));
            String detail = e.get("detail") == null ? "" : String.valueOf(e.get("detail"));
            Object hp = e.get("hpLeft");
            if ("落空".equals(detail) || "MISS".equals(detail)) {
                line.append(actor).append(" 的攻击被闪避；");
                continue;
            }
            if ("伤害减半".equals(detail)) {
                line.append(actor).append(" 格挡成功，伤害减半；");
                continue;
            }
            boolean selfSide = "反击".equals(action) || "大海无量".equals(action)
                    || "企鹅挠痒".equals(action);
            line.append(actor).append(" ").append(action).append("，").append(detail);
            if (hp instanceof Number) {
                line.append("（").append(selfSide ? "自身" : "对手")
                        .append("剩余 ").append(((Number) hp).intValue()).append(" 血）");
            }
            line.append("；");
        }
        if (line.charAt(line.length() - 1) == '；') line.setLength(line.length() - 1);
        return line.append("。").toString();
    }

    /** 推进日常任务并发奖（经验走升级流程，积分直接入账）。 */
    private void handleQuests(Long petId, String... actions) {
        for (String action : actions) {
            for (PetDailyQuest q : dailyQuests.onAction(petId, action)) {
                applyLevel(petId, q.getRewardExp() == null ? 0 : q.getRewardExp());
                Pet pet = require(petId);
                pet.setPoints((pet.getPoints() == null ? 0 : pet.getPoints())
                        + (q.getRewardPoints() == null ? 0 : q.getRewardPoints()));
                pets.updateById(pet);
                event(petId, "daily_quest:" + q.getQuestCode(), q.getTitle() + " 完成", null);
                syncRanking(petId);
            }
        }
    }

    public List<Map<String, Object>> dailyQuests(Long petId) {
        return dailyQuests.today(petId);
    }

    public Map<String, Object> attributes(Long petId) {
        Pet pet = require(petId);
        PetAttributes a = attributes.selectById(petId);
        Map<String, Integer> skillMap = equippedSkills(petId);
        Map<String, Object> state = stateOf(pet);
        Map<String, Object> derived = PetRules.derived(a.getLifeBase(), a.getStrengthBase(),
                a.getAgilityBase(), a.getSpeedBase(), skillMap, state);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("life", a.getLifeBase());
        m.put("strength", a.getStrengthBase());
        m.put("agility", a.getAgilityBase());
        m.put("speed", a.getSpeedBase());
        m.put("derived", derived);
        return m;
    }

    public Map<String, Object> skills(Long petId) {
        Map<String, Object> m = new LinkedHashMap<>();
        List<Map<String, Object>> ws = new ArrayList<>();
        for (PetWeapon w : weapons.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PetWeapon>()
                .eq("pet_id", petId))) {
            PetCatalog.Item item = PetCatalog.weapon(w.getCode());
            if (item != null) ws.add(item.toMap(w.getStar(), w.getItemLevel() == null ? 1 : w.getItemLevel()));
        }
        List<Map<String, Object>> ss = new ArrayList<>();
        for (PetSkill s : skills.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PetSkill>()
                .eq("pet_id", petId))) {
            PetCatalog.Item item = PetCatalog.skill(s.getCode());
            if (item != null) ss.add(item.toMap(s.getStar(), s.getItemLevel() == null ? 1 : s.getItemLevel()));
        }
        m.put("weapons", ws);
        m.put("skills", ss);
        return m;
    }

    public Map<String, Object> battles(Long petId, String mode, int limit) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (PetBattleLog b : battles.recent(petId, mode == null ? "ALL" : mode, limit)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.getId());
            m.put("mode", b.getMode());
            m.put("opponent", b.getOpponentName());
            m.put("result", b.getResult());
            m.put("expGain", b.getExpGain());
            m.put("pointsGain", b.getPointsGain());
            m.put("powerBefore", b.getPowerBefore());
            m.put("powerAfter", b.getPowerAfter());
            m.put("createdAt", b.getCreatedAt());
            m.put("status", "RUNNING".equals(b.getStatus()) || "SETTLING".equals(b.getStatus())
                    ? "RUNNING" : "FINISHED");
            m.put("readyAt", b.getReadyAt() == null ? null : b.getReadyAt().toString());
            list.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("list", list);
        return out;
    }

    public Map<String, Object> battleDetail(Long petId, Long battleId) {
        PetBattleLog b = battles.selectById(battleId);
        if (b == null || !b.getPetId().equals(petId)) throw new BusinessException(CODE_NOT_FOUND, "战报不存在");
        if ("RUNNING".equals(b.getStatus()) || "SETTLING".equals(b.getStatus())) return pendingBrief(b);
        return fullBattle(b);
    }

    /** 已结算战报的完整内容（含回放与奖励）。 */
    private Map<String, Object> fullBattle(PetBattleLog b) {
        return fullBattle(b, 0);
    }

    /** @param afterRound 已转述到第几回合；结算后仍只补发之后的战况。 */
    private Map<String, Object> fullBattle(PetBattleLog b, int afterRound) {
        Map<String, Object> reward = parse(b.getRewardJson()) == null
                ? new LinkedHashMap<>() : (Map<String, Object>) parse(b.getRewardJson());
        List<?> rounds = lockedRounds(b);
        List<String> narration = new ArrayList<>();
        List<String> newNarration = new ArrayList<>();
        for (Object r : rounds) {
            String line = narrateRound(r);
            if (line.isEmpty()) continue;
            narration.add(line);
            if (roundNumber(r) > afterRound) newNarration.add(line);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", b.getId());
        m.put("battleId", b.getId());
        m.put("status", "FINISHED");
        m.put("mode", b.getMode());
        m.put("opponent", b.getOpponentName());
        m.put("result", b.getResult());
        m.put("expGain", b.getExpGain());
        m.put("pointsGain", b.getPointsGain());
        m.put("powerBefore", b.getPowerBefore());
        m.put("powerAfter", b.getPowerAfter());
        m.put("expCapped", Boolean.TRUE.equals(reward.get("expCapped")));
        m.put("gearGained", reward.get("gearGained"));
        m.put("roundCount", rounds.size());
        m.put("lastRound", rounds.size());
        m.put("narration", narration);
        m.put("newNarration", newNarration);
        m.put("rounds", rounds);
        m.put("startedAt", b.getStartedAt() == null ? null : b.getStartedAt().toString());
        m.put("finishedAt", b.getFinishedAt() == null ? null : b.getFinishedAt().toString());
        return m;
    }

    public Map<String, Object> tasks(Long petId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("current", currentTask(petId));
        List<Map<String, Object>> history = new ArrayList<>();
        for (PetTaskLog t : tasks.all(petId)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", t.getId());
            item.put("goalText", t.getGoalText());
            item.put("targetJson", parse(t.getTargetJson()));
            item.put("status", t.getStatus());
            item.put("progressJson", parse(t.getProgressJson()));
            item.put("createdAt", t.getCreatedAt());
            item.put("updatedAt", t.getUpdatedAt());
            history.add(item);
        }
        m.put("history", history);
        return m;
    }

    /** 事件动作中文名：内部 action 保持英文键，只对外展示中文描述。 */
    private static String actionText(String action) {
        if (action == null || action.isEmpty()) return "智能体行动";
        String key = action.split(":", 2)[0];
        switch (key) {
            case "create": return "宠物创建";
            case "train": return "历练";
            case "challenge": return "发起挑战";
            case "challenge_pvp": return "发起擂台挑战";
            case "rest": return "休息";
            case "configure": return "调整搭配";
            case "set_goal": return "设定目标";
            case "get_state": return "查看状态";
            case "get_battle": return "查看战斗";
            case "get_report": return "查看战报";
            case "battle_start": return "战斗开始";
            case "battle_finish": return "战斗结束";
            case "daily_quest": return "完成日常任务";
            case "dungeon_first": return "副本首通";
            case "gear_drop": return "获得装备";
            case "pause": return "暂停托管";
            case "reset": return "重置链接";
            case "enable": return "恢复托管";
            default: return "智能体行动";
        }
    }

    public Map<String, Object> events(Long petId, int limit) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (PetEventLog e : events.recent(petId, limit)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("action", e.getAction());
            m.put("actionText", actionText(e.getAction()));
            m.put("payload", parse(e.getPayloadJson()));
            m.put("code", e.getCode());
            m.put("createdAt", e.getCreatedAt());
            list.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("list", list);
        return out;
    }

    public Map<String, Object> rankings(String type) {
        String column = "wins".equals(type) ? "wins" : ("points".equals(type) ? "points" : "power");
        List<Map<String, Object>> rows = pets.ranking(column);
        List<Map<String, Object>> list = new ArrayList<>();
        int rank = 0;
        for (Map<String, Object> row : rows) {
            Map<String, Object> m = new LinkedHashMap<>(row);
            m.put("rank", ++rank);
            m.put("owner", maskEmail(String.valueOf(row.get("name"))));
            list.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("list", list);
        out.put("type", column);
        return out;
    }

    public Map<String, Object> connection(Long ownerId) {
        Long petId = petIdOf(ownerId);
        if (petId == null) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", "NONE");
            return m;
        }
        Pet pet = require(petId);
        PetAgentKey key = agentKeys.activeByPet(petId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("petName", pet.getName());
        m.put("status", key == null ? "PAUSED" : "ACTIVE");
        m.put("link", key == null ? "" : links.decryptLink(key));
        m.put("createdAt", key == null ? null : key.getCreatedAt());
        m.put("lastUsedAt", key == null ? null : key.getLastUsedAt());
        m.put("aiStatus", aiStatus(petId));
        // 租约占用：旧连接未断开时会挡住新连接，主人需要能看到并可一键解除。
        boolean occupied = key != null && key.getLeaseUntil() != null
                && key.getLeaseUntil().isAfter(LocalDateTime.now()) && key.getLeaseOwner() != null;
        m.put("occupied", occupied);
        m.put("occupiedUntil", occupied ? key.getLeaseUntil() : null);
        return m;
    }

    // ---------- 写操作 ----------

    @Transactional
    public Map<String, Object> create(Long ownerId, String name, String species) {
        Long existing = petIdOf(ownerId);
        if (existing != null) throw new BusinessException(CODE_ILLEGAL, "已有宠物");
        if (name == null || name.trim().isEmpty() || name.length() > 16) {
            throw new BusinessException(CODE_ILLEGAL, "名字需 1-16 字");
        }
        Pet pet = new Pet();
        pet.setOwnerId(ownerId);
        pet.setName(name.trim());
        pet.setSpecies(species == null || species.isEmpty() ? "ink" : species);
        pet.setLevel(1);
        pet.setExp(0L);
        pet.setTitle(PetRules.title(1));
        pet.setStamina(100);
        pet.setStaminaUpdatedAt(LocalDateTime.now());
        pet.setRestLeftToday(3);
        pet.setResetDate(LocalDate.now().toString());
        pet.setPoints(0);
        pet.setWins(0);
        pet.setLosses(0);
        pet.setBattleStreak(0);
        pet.setBattleCount(0);
        pet.setStatus("NORMAL");
        pets.insert(pet);

        PetAttributes a = new PetAttributes();
        a.setPetId(pet.getId());
        a.setLifeBase(65);
        a.setStrengthBase(5);
        a.setAgilityBase(5);
        a.setSpeedBase(5);
        a.setDeepFocus(0);
        a.setGuaranteeNext(0);
        attributes.insert(a);

        grantStarter(pet.getId());
        links.issue(pet.getId());
        syncRanking(pet.getId());
        event(pet.getId(), "create", "宠物创建成功", null);
        return summary(pet.getId());
    }

    public Map<String, Object> train(Long petId, String projectCode, String dungeonCode) {
        return train(petId, projectCode, dungeonCode, true);
    }

    /**
     * 历练/刷副本。次数用尽后 expAllowed=false：照常消耗体力、照常掉落装备，
     * 但不再给经验（首通积分仍给）。
     */
    @Transactional
    public Map<String, Object> train(Long petId, String projectCode, String dungeonCode, boolean expAllowed) {
        Pet pet = require(petId);
        refreshStamina(pet);
        // 工具描述里的通用 project="dungeon" 用 dungeonCode 解析到具体副本
        if ("dungeon".equals(projectCode) && dungeonCode != null) projectCode = dungeonCode;
        PetCatalog.Project project = PetCatalog.project(projectCode);
        if (project == null) throw new BusinessException(CODE_ILLEGAL, "历练项目不存在");
        if (project.dungeon && (dungeonCode == null || !PetCatalog.isDungeon(dungeonCode))) {
            throw new BusinessException(CODE_ILLEGAL, "副本不存在");
        }
        if (pet.getLevel() < project.minLevel) throw new BusinessException(CODE_ILLEGAL, "等级不足");
        if (pet.getStamina() < project.stamina) throw new BusinessException(CODE_STAMINA, "体力不足");

        pet.setStamina(pet.getStamina() - project.stamina);
        pets.updateById(pet);

        int exp = expAllowed ? project.exp : 0;
        boolean firstClear = false;
        if (project.dungeon && !firstCleared(petId, dungeonCode)) {
            if (expAllowed) exp += 200;
            firstClear = true;
            event(petId, "dungeon_first:" + dungeonCode, "副本首通 +100 积分"
                    + (expAllowed ? " +200 经验" : "（今日经验次数已用完）"), null);
            pet.setPoints(pet.getPoints() + 100);
            pets.updateById(pet);
        }
        if ("meditate".equals(projectCode) && expAllowed) {
            PetAttributes a = attributes.selectById(petId);
            bumpRandomAttr(a);
            attributes.updateById(a);
        }
        // 次数用尽也照常掉装备，这正是继续刷副本的动力
        Object gear = project.dungeon ? tryDropGear(petId, PetLoot.SOURCE_DUNGEON) : null;
        Map<String, Object> levelUp = applyLevel(petId, exp);
        // 超额行动只给积分和装备，不推进日常任务（否则任务奖励经验会绕过「没有经验」）
        if (expAllowed) {
            handleQuests(petId, project.dungeon ? new String[]{"train", "dungeon"} : new String[]{"train"});
        }

        PetTrainingLog log = new PetTrainingLog();
        log.setPetId(petId);
        log.setProject(projectCode);
        log.setDungeonCode(dungeonCode);
        log.setStaminaCost(project.stamina);
        log.setExpGain(exp);
        log.setAttrGainJson(toJson(levelUp.get("attrGains")));
        Map<String, Object> reward = new LinkedHashMap<>();
        reward.put("firstClear", firstClear);
        reward.put("expCapped", !expAllowed);
        if (gear != null) reward.put("gear", gear);
        log.setRewardJson(toJson(reward));
        log.setCreatedAt(LocalDateTime.now());
        trainings.insert(log);
        syncRanking(petId);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("expGain", exp);
        out.put("expCapped", !expAllowed);
        out.put("gearGained", gear);
        out.putAll(levelUp);
        out.put("staminaLeft", pet.getStamina());
        out.put("reward", parse(log.getRewardJson()));
        return out;
    }

    public Map<String, Object> challenge(Long petId, String mode, String dungeonCode, Long targetPetId) {
        return challenge(petId, mode, dungeonCode, targetPetId, true);
    }

    /**
     * 发起挑战：只锁定本场战斗的结果并开始计时，不立即结算、不返回 result/rounds。
     * 战斗之间没有冷却；同一次战斗必须等 readyAt 后由 get_battle 结算。
     * 次数用尽仍可战斗，只是 expAllowed=false 时经验为 0。
     */
    @Transactional
    public Map<String, Object> challenge(Long petId, String mode, String dungeonCode, Long targetPetId,
                                         boolean expAllowed) {
        PetBattleLog active = battles.active(petId);
        if (active != null) {
            Map<String, Object> waiting = pendingBrief(active);
            waiting.put("startedNow", false);
            waiting.put("message", "上一场战斗尚未结算，请用 get_battle 查询，不能重复开战");
            return waiting;
        }

        Pet pet = require(petId);
        refreshStamina(pet);
        if (pet.getStamina() < 10) throw new BusinessException(CODE_STAMINA, "体力不足");
        pet.setStamina(pet.getStamina() - 10);
        pets.updateById(pet);

        String foeName;
        int powerBefore = powerOf(petId);
        BattleEngine.Fighter selfFighter = fighterOf(petId);
        BattleEngine.Fighter foeFighter;
        if ("PVE".equalsIgnoreCase(mode)) {
            PetCatalog.Project dungeon = PetCatalog.project(dungeonCode);
            if (dungeon == null || !dungeon.dungeon) throw new BusinessException(CODE_TARGET, "副本不存在");
            if (pet.getLevel() < dungeon.minLevel) throw new BusinessException(CODE_ILLEGAL, "等级不足");
            foeName = dungeon.name + "守卫";
            foeFighter = BattleEngine.dungeonFoe(foeName, pet.getLevel(),
                    (int) (System.nanoTime() & 0x7fffffff));
        } else if ("PVP".equalsIgnoreCase(mode)) {
            if (targetPetId == null || targetPetId.equals(petId)) {
                throw new BusinessException(CODE_TARGET, "目标不存在");
            }
            Pet target = pets.selectById(targetPetId);
            if (target == null) throw new BusinessException(CODE_TARGET, "目标不存在");
            foeName = target.getName();
            foeFighter = fighterOf(targetPetId);
        } else {
            throw new BusinessException(CODE_ILLEGAL, "模式不合法");
        }

        // 结果在开战时锁定，等待期间改装备/目标都不会改变本场结果
        BattleEngine.Outcome outcome = BattleEngine.fight(selfFighter, foeFighter);
        int expGain = expAllowed ? ("WIN".equals(outcome.result) ? 80 : 30) : 0;
        int pointsGain = "WIN".equals(outcome.result) ? 50 : 10;
        Map<String, Object> pending = new LinkedHashMap<>();
        pending.put("result", outcome.result);
        pending.put("rounds", outcome.rounds);
        pending.put("expGain", expGain);
        pending.put("pointsGain", pointsGain);
        pending.put("powerBefore", powerBefore);
        pending.put("expAllowed", expAllowed);

        LocalDateTime now = LocalDateTime.now();
        PetBattleLog log = new PetBattleLog();
        log.setPetId(petId);
        log.setMode(mode.toUpperCase());
        log.setOpponentRef("PVP".equalsIgnoreCase(mode) ? String.valueOf(targetPetId) : dungeonCode);
        log.setOpponentName(foeName);
        log.setStatus("RUNNING");
        log.setResult("PENDING");
        log.setRoundsJson("[]");
        log.setPendingJson(toJson(pending));
        log.setExpGain(0);
        log.setPointsGain(0);
        log.setPowerBefore(powerBefore);
        log.setPowerAfter(powerBefore);
        log.setStartedAt(now);
        log.setReadyAt(now.plusSeconds(battleDurationSeconds));
        log.setCreatedAt(now);
        battles.insert(log);

        Map<String, Object> startInfo = new LinkedHashMap<>();
        startInfo.put("mode", mode.toUpperCase());
        startInfo.put("opponent", foeName);
        startInfo.put("readyAt", log.getReadyAt().toString());
        event(petId, "battle_start", toJson(startInfo), null);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("battleId", log.getId());
        out.put("status", "RUNNING");
        out.put("startedNow", true);
        out.put("mode", mode.toUpperCase());
        out.put("opponent", foeName);
        out.put("expCapped", !expAllowed);
        out.put("staminaLeft", pet.getStamina());
        out.put("progress", 0);
        out.put("readyAt", log.getReadyAt().toString());
        out.put("nextPollAt", now.plusSeconds(battlePollSeconds).toString());
        out.put("battlePacing", battlePacing());
        out.put("roundCount", pending.get("rounds") instanceof List ? ((List<?>) pending.get("rounds")).size() : 0);
        out.put("lastRound", 0);
        out.put("narration", new ArrayList<>());
        out.put("newNarration", new ArrayList<>());
        out.put("message", "战斗已开始；按 nextPollAt 用 get_battle 取回新战况并讲给用户，readyAt 后才揭晓结果");
        return out;
    }

    /**
     * 一口气模式：开战并立即结算，一次返回全程中文战况、胜负与奖励。
     * 面向豆包/千问这类被动对话式 AI：它们无法在一条任务里定时轮询，
     * 把"边打边等"压缩成"一次拿全、由 AI 讲成一整场"。
     * 若已有未结算战斗，则直接结算那一场，不重复开战、不重复扣次数。
     */
    @Transactional
    public Map<String, Object> playBattle(Long petId, String mode, String dungeonCode,
                                          Long targetPetId, boolean expAllowed) {
        PetBattleLog active = battles.active(petId);
        boolean startedNow = false;
        if (active == null) {
            Map<String, Object> started = challenge(petId, mode, dungeonCode, targetPetId, expAllowed);
            if (!Boolean.TRUE.equals(started.get("startedNow"))) {
                return started;
            }
            startedNow = true;
            active = battles.selectById(((Number) started.get("battleId")).longValue());
        }
        Map<String, Object> out = settleBattle(active);
        out.put("startedNow", startedNow);
        out.put("playedNow", true);
        out.put("message", "本场战斗已完整打完；请把 narration 逐条讲给主人，再揭晓 result 与奖励");
        return out;
    }

    /** AI/主人查询单场战斗：未到 readyAt 只给已解锁的过程播报，到点才结算并返回完整结果。 */
    public Map<String, Object> getBattle(Long petId, Long battleId) {
        return getBattle(petId, battleId, 0);
    }

    /** @param afterRound 上次已转述到第几回合，只补发之后的战况。 */
    @Transactional
    public Map<String, Object> getBattle(Long petId, Long battleId, int afterRound) {
        PetBattleLog b;
        if (battleId == null) {
            PetBattleLog active = battles.active(petId);
            if (active == null) return battles(petId, "ALL", 20);
            b = active;
        } else {
            b = battles.selectById(battleId);
        }
        if (b == null || !b.getPetId().equals(petId)) throw new BusinessException(CODE_NOT_FOUND, "战斗不存在");
        if ("FINISHED".equals(b.getStatus())) return fullBattle(b, afterRound);
        if (b.getReadyAt() != null && LocalDateTime.now().isBefore(b.getReadyAt())) {
            return pendingBrief(b, afterRound);
        }
        return settleBattle(b);
    }

    /** 到点结算；用 SETTLING 抢占避免并发重复发奖，任何失败都会随事务回滚。 */
    private Map<String, Object> settleBattle(PetBattleLog snapshot) {
        Long id = snapshot.getId();
        if (battles.markSettling(id) == 0) {
            PetBattleLog fresh = battles.selectById(id);
            return fresh == null || "FINISHED".equals(fresh.getStatus()) ? fullBattle(fresh) : pendingBrief(fresh);
        }
        PetBattleLog log = battles.selectById(id);
        Object raw = parse(log.getPendingJson());
        if (!(raw instanceof Map)) throw new BusinessException(CODE_NOT_FOUND, "战斗快照丢失");
        Map<String, Object> pending = (Map<String, Object>) raw;
        String result = String.valueOf(pending.get("result"));
        List<?> rounds = pending.get("rounds") instanceof List ? (List<?>) pending.get("rounds") : new ArrayList<>();
        int expGain = ((Number) pending.get("expGain")).intValue();
        int pointsGain = ((Number) pending.get("pointsGain")).intValue();
        int powerBefore = ((Number) pending.get("powerBefore")).intValue();
        boolean expAllowed = Boolean.TRUE.equals(pending.get("expAllowed"));

        Pet pet = require(log.getPetId());
        boolean win = "WIN".equals(result);
        int streak = win ? Math.max(1, pet.getBattleStreak() + 1) : Math.min(-1, pet.getBattleStreak() - 1);
        pets.applyBattle(pet.getId(), pointsGain, win ? 1 : 0, win ? 0 : 1, streak);
        Object gear = "PVE".equals(log.getMode())
                ? tryDropGear(pet.getId(), PetLoot.SOURCE_DUNGEON) : null;
        applyLevel(pet.getId(), expGain);
        List<String> questActions = new ArrayList<>();
        questActions.add("battle");
        if (win) questActions.add("win");
        if ("PVE".equals(log.getMode())) questActions.add("dungeon");
        if (expAllowed) handleQuests(pet.getId(), questActions.toArray(new String[0]));
        syncRanking(pet.getId());

        Map<String, Object> reward = new LinkedHashMap<>();
        reward.put("expCapped", !expAllowed);
        if (gear != null) reward.put("gearGained", gear);
        battles.finish(id, result, toJson(rounds), expGain, pointsGain, powerOf(pet.getId()), toJson(reward));
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("result", result);
        info.put("expGain", expGain);
        info.put("pointsGain", pointsGain);
        event(pet.getId(), "battle_finish", toJson(info), null);
        return fullBattle(battles.selectById(id));
    }

    @Transactional
    public Map<String, Object> rest(Long petId) {
        Pet pet = require(petId);
        LocalDate today = LocalDate.now();
        if (!today.toString().equals(pet.getResetDate())) {
            pet.setResetDate(today.toString());
            pet.setRestLeftToday(3);
        }
        if (pet.getRestLeftToday() <= 0) throw new BusinessException(CODE_LIMIT, "今日休息次数已用完");
        pet.setRestLeftToday(pet.getRestLeftToday() - 1);
        pet.setStamina(100);
        pet.setStaminaUpdatedAt(LocalDateTime.now());
        pets.updateById(pet);
        handleQuests(petId, "rest");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("stamina", 100);
        out.put("restLeftToday", pet.getRestLeftToday());
        return out;
    }

    @Transactional
    public Map<String, Object> configure(Long petId, List<String> weaponIds, List<String> skillIds) {
        List<PetWeapon> ownedW = weapons.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PetWeapon>()
                .eq("pet_id", petId));
        List<PetSkill> ownedS = skills.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PetSkill>()
                .eq("pet_id", petId));
        if (weaponIds == null || weaponIds.size() > 3 || skillIds == null || skillIds.size() > 4) {
            throw new BusinessException(CODE_ILLEGAL, "装备数量超限");
        }
        Set<String> wCodes = new HashSet<>(weaponIds);
        Set<String> sCodes = new HashSet<>(skillIds);
        if (wCodes.size() != weaponIds.size() || sCodes.size() != skillIds.size()) {
            throw new BusinessException(CODE_ILLEGAL, "不可重复装备");
        }
        for (PetWeapon w : ownedW) {
            boolean on = wCodes.contains(w.getCode());
            if (on) wCodes.remove(w.getCode());
            if ((on ? 1 : 0) != w.getEquipped()) {
                w.setEquipped(on ? 1 : 0);
                weapons.updateById(w);
            }
        }
        for (PetSkill s : ownedS) {
            boolean on = sCodes.contains(s.getCode());
            if (on) sCodes.remove(s.getCode());
            if ((on ? 1 : 0) != s.getEquipped()) {
                s.setEquipped(on ? 1 : 0);
                skills.updateById(s);
            }
        }
        if (!wCodes.isEmpty() || !sCodes.isEmpty()) throw new BusinessException(CODE_ILLEGAL, "未拥有该武器或技能");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("weapons", skills(petId).get("weapons"));
        out.put("skills", skills(petId).get("skills"));
        out.put("power", powerOf(petId));
        return out;
    }

    @Transactional
    public Map<String, Object> setGoal(Long petId, String goalText, String targetJson,
                                       String status, Long taskId, String progressJson) {
        if (goalText == null || goalText.trim().isEmpty()) throw new BusinessException(CODE_ILLEGAL, "任务摘要不能为空");
        if ("RUNNING".equals(status) || status == null) {
            tasks.supersedeRunning(petId);
            PetTaskLog task = new PetTaskLog();
            task.setPetId(petId);
            task.setGoalText(goalText.trim());
            task.setTargetJson(targetJson);
            task.setProgressJson(progressJson);
            task.setStatus("RUNNING");
            tasks.insert(task);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("taskId", task.getId());
            out.put("status", "RUNNING");
            out.put("createdAt", task.getCreatedAt());
            return out;
        }
        PetTaskLog task = taskId == null ? null : tasks.selectById(taskId);
        if (task == null || !task.getPetId().equals(petId)) throw new BusinessException(CODE_TARGET, "任务不存在");
        task.setStatus(status);
        task.setProgressJson(progressJson != null ? progressJson : task.getProgressJson());
        task.setGoalText(goalText.trim());
        tasks.updateById(task);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("taskId", task.getId());
        out.put("status", status);
        out.put("updatedAt", LocalDateTime.now());
        return out;
    }

    /** 主人一键断开智能体连接：清租约并作废当前会话，智能体下次调用自动重连，链接不变。 */
    @Transactional
    public void freeLease(Long ownerId) {
        Long petId = petIdOf(ownerId);
        if (petId == null) return;
        PetAgentKey key = agentKeys.activeByPet(petId);
        if (key == null) return;
        agentKeys.releaseLease(key.getId());
        // 只关掉占着租约的旧会话；已经建好但抢不到租约的新会话要保留，解除后立刻接管。
        if (key.getLeaseOwner() != null) sessions.close(key.getLeaseOwner());
        event(petId, "free_lease", "主人解除智能体占用", null);
    }

    @Transactional
    public void pause(Long ownerId) {
        Long petId = petIdOf(ownerId);
        if (petId == null) return;
        agentKeys.revokeAll(petId);
        event(petId, "pause", "主人暂停托管", null);
    }

    @Transactional
    public Map<String, Object> reset(Long ownerId) {
        Long petId = petIdOf(ownerId);
        if (petId == null) throw new BusinessException(CODE_NOT_FOUND, "宠物不存在");
        agentKeys.revokeAll(petId);
        links.issue(petId);
        event(petId, "reset", "主人重置托管链接", null);
        return connection(ownerId);
    }

    @Transactional
    public Map<String, Object> enable(Long ownerId) {
        Long petId = petIdOf(ownerId);
        if (petId == null) throw new BusinessException(CODE_NOT_FOUND, "宠物不存在");
        PetAgentKey active = agentKeys.activeByPet(petId);
        if (active == null) links.issue(petId);
        return connection(ownerId);
    }

    // ---------- 内部方法 ----------

    public void event(Long petId, String action, String payload, String code) {
        PetEventLog e = new PetEventLog();
        e.setPetId(petId);
        e.setAction(action);
        e.setPayloadJson(payload);
        e.setCode(code);
        e.setCreatedAt(LocalDateTime.now());
        events.insert(e);
    }

    private String aiStatus(Long petId) {
        PetAgentKey key = agentKeys.activeByPet(petId);
        if (key == null) return "PAUSED";
        if (key.getLeaseUntil() != null && key.getLeaseUntil().isAfter(LocalDateTime.now())) return "ONLINE";
        return "OFFLINE";
    }

    private Map<String, Object> currentTask(Long petId) {
        List<PetTaskLog> list = tasks.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PetTaskLog>()
                .eq("pet_id", petId).eq("status", "RUNNING").orderByDesc("id"));
        if (list.isEmpty()) return null;
        PetTaskLog t = list.get(0);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("taskId", t.getId());
        m.put("text", t.getGoalText());
        m.put("goalText", t.getGoalText());
        m.put("targetJson", parse(t.getTargetJson()));
        m.put("progressJson", parse(t.getProgressJson()));
        m.put("status", t.getStatus());
        m.put("updatedAt", t.getUpdatedAt());
        return m;
    }

    private void refreshStamina(Pet pet) {
        pets.recoverStamina(pet.getId());
        Pet fresh = pets.selectById(pet.getId());
        pet.setStamina(fresh.getStamina());
        pet.setPoints(fresh.getPoints());
        pet.setBattleStreak(fresh.getBattleStreak());
    }

    private int powerOf(Long petId) {
        Pet pet = require(petId);
        Map<String, Object> d = attributes(petId).get("derived") == null
                ? new LinkedHashMap<>() : (Map<String, Object>) attributes(petId).get("derived");
        Map<String, Object> skillsData = skills(petId);
        int weaponStars = 0;
        int skillStars = 0;
        int weaponLevels = 0;
        int skillLevels = 0;
        for (Object o : (List<?>) skillsData.get("weapons")) {
            Map<?, ?> row = (Map<?, ?>) o;
            weaponStars += ((Number) row.get("star")).intValue();
            Object lv = row.get("level");
            weaponLevels += lv == null ? 1 : ((Number) lv).intValue();
        }
        for (Object o : (List<?>) skillsData.get("skills")) {
            Map<?, ?> row = (Map<?, ?>) o;
            skillStars += ((Number) row.get("star")).intValue();
            Object lv = row.get("level");
            skillLevels += lv == null ? 1 : ((Number) lv).intValue();
        }
        return PetRules.power(d, weaponStars, skillStars, pet.getLevel(), weaponLevels, skillLevels);
    }

    private BattleEngine.Fighter fighterOf(Long petId) {
        Pet pet = require(petId);
        Map<String, Object> d = (Map<String, Object>) attributes(petId).get("derived");
        Map<String, Integer> skillMap = equippedSkills(petId);
        List<PetWeapon> equippedW = weapons.equipped(petId);
        PetCatalog.Item weapon = null;
        int star = 0;
        int weaponLevel = 0;
        if (!equippedW.isEmpty()) {
            PetWeapon w = equippedW.get(0);
            weapon = PetCatalog.weapon(w.getCode());
            star = w.getStar();
            weaponLevel = w.getItemLevel() == null ? 1 : w.getItemLevel();
        }
        Map<String, Object> state = stateOf(pet);
        double reduce = ((Number) d.get("damageReduce")).doubleValue();
        double damageBonus = ((Number) state.getOrDefault("damageBonus", 0)).doubleValue();
        if (damageBonus < 0) reduce = Math.min(0.9, reduce - damageBonus);
        return new BattleEngine.Fighter(pet.getName(),
                ((Number) d.get("life")).intValue(),
                ((Number) d.get("strength")).intValue(),
                ((Number) d.get("agility")).intValue(),
                ((Number) d.get("speed")).intValue(),
                ((Number) d.get("dodge")).doubleValue(),
                ((Number) d.get("crit")).doubleValue(),
                ((Number) d.get("combo")).doubleValue(),
                reduce,
                ((Number) d.get("attacks")).intValue(),
                weapon, star, weaponLevel, skillMap);
    }

    private Map<String, Integer> equippedSkills(Long petId) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (PetSkill s : skills.equipped(petId)) {
            if (s.getEquipped() != null && s.getEquipped() == 1) map.put(s.getCode(), s.getStar());
        }
        return map;
    }

    private Map<String, Object> stateOf(Pet pet) {
        return PetRules.stateFor(pet.getBattleCount() == null ? 0 : pet.getBattleCount(),
                pet.getBattleStreak() == null ? 0 : pet.getBattleStreak(), pet.getLevel());
    }

    /** 升级：每次升级随机成长 + 武器/技能，返回属性与掉落摘要。 */
    private Map<String, Object> applyLevel(Long petId, long expGain) {
        Pet pet = require(petId);
        PetRules.LevelResult r = PetRules.applyExp(pet.getLevel(), pet.getExp(), expGain);
        Map<String, Object> gains = new LinkedHashMap<>();
        List<Object> rewards = new ArrayList<>();
        if (r.levelsGained > 0) {
            // 先落新等级，掉落装备的等级按升级后的等级段计算
            pet.setLevel(pet.getLevel() + r.levelsGained);
            pet.setExp(r.expLeft);
            pet.setTitle(PetRules.title(pet.getLevel()));
            pets.updateById(pet);
            PetAttributes a = attributes.selectById(petId);
            for (int i = 0; i < r.levelsGained; i++) {
                // 潜心修炼只影响属性成长：两维各 +1，不再保底给装备
                boolean focused = RANDOM.nextDouble() < 0.25;
                a.setLifeBase(a.getLifeBase() + 2);
                if (focused) {
                    int first = RANDOM.nextInt(3);
                    int second = (first + 1 + RANDOM.nextInt(2)) % 3;
                    bump(a, first, gains);
                    bump(a, second, gains);
                    a.setDeepFocus(1);
                } else {
                    bump(a, RANDOM.nextInt(3), gains);
                    a.setDeepFocus(0);
                }
                a.setGuaranteeNext(0);
                Object reward = tryDropGear(petId, PetLoot.SOURCE_LEVEL_UP);
                if (reward != null) rewards.add(reward);
            }
            attributes.updateById(a);
        } else {
            pet.setExp(r.expLeft);
            pets.updateById(pet);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("levelUp", r.levelsGained > 0);
        out.put("newLevel", pet.getLevel());
        out.put("attrGains", gains);
        out.put("weaponOrSkillGained", rewards.isEmpty() ? null : rewards.get(0));
        return out;
    }

    private void bump(PetAttributes a, int index, Map<String, Object> gains) {
        switch (index) {
            case 0:
                a.setStrengthBase(a.getStrengthBase() + 1);
                gains.merge("strength", 1, (x, y) -> (Integer) x + (Integer) y);
                break;
            case 1:
                a.setAgilityBase(a.getAgilityBase() + 1);
                gains.merge("agility", 1, (x, y) -> (Integer) x + (Integer) y);
                break;
            default:
                a.setSpeedBase(a.getSpeedBase() + 1);
                gains.merge("speed", 1, (x, y) -> (Integer) x + (Integer) y);
        }
    }

    private void bumpRandomAttr(PetAttributes a) {
        bump(a, RANDOM.nextInt(3), new LinkedHashMap<>());
        attributes.updateById(a);
    }

    /** 新宠物送一件 1 级基础武器（板砖），保证能战斗；其余装备全靠升级/副本极低概率掉落。 */
    private void grantStarter(Long petId) {
        PetCatalog.Item item = PetCatalog.weapon("brick");
        PetWeapon w = new PetWeapon();
        w.setPetId(petId);
        w.setCode(item.code);
        w.setName(item.name);
        w.setType(item.type);
        w.setItemLevel(1);
        w.setStar(0);
        w.setEquipped(1);
        weapons.insert(w);
    }

    /**
     * 极低概率掉落装备：来源为升级或副本；装备等级由宠物等级段决定（1~5），
     * 等级越高掉率越低。重复掉落升星（上限 5）并把等级取更高者；
     * 槽位已满则转 50 积分，不给经验。
     */
    private Object tryDropGear(Long petId, String source) {
        Pet pet = require(petId);
        if (!PetLoot.roll(RANDOM, source, pet.getLevel())) return null;
        int level = PetLoot.tier(pet.getLevel());
        Map<String, Object> gained;
        if (RANDOM.nextBoolean()) {
            PetCatalog.Item item = PetCatalog.WEAPONS.get(RANDOM.nextInt(PetCatalog.WEAPONS.size()));
            List<PetWeapon> owned = weapons.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PetWeapon>()
                    .eq("pet_id", petId).eq("code", item.code));
            if (!owned.isEmpty()) {
                PetWeapon w = owned.get(0);
                int star = w.getStar() == null ? 0 : w.getStar();
                w.setStar(Math.min(5, star + 1));
                if (w.getItemLevel() == null || level > w.getItemLevel()) w.setItemLevel(level);
                weapons.updateById(w);
                gained = item.toMap(w.getStar(), w.getItemLevel());
                gained.put("upgrade", true);
            } else if (weapons.selectCount(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PetWeapon>()
                    .eq("pet_id", petId)) >= 3) {
                grantPoints(petId, 50);
                return null;
            } else {
                PetWeapon w = new PetWeapon();
                w.setPetId(petId);
                w.setCode(item.code);
                w.setName(item.name);
                w.setType(item.type);
                w.setItemLevel(level);
                w.setStar(0);
                w.setEquipped(0);
                weapons.insert(w);
                gained = item.toMap(0, level);
            }
        } else {
            PetCatalog.Item item = PetCatalog.SKILLS.get(RANDOM.nextInt(PetCatalog.SKILLS.size()));
            List<PetSkill> owned = skills.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PetSkill>()
                    .eq("pet_id", petId).eq("code", item.code));
            if (!owned.isEmpty()) {
                PetSkill s = owned.get(0);
                int star = s.getStar() == null ? 0 : s.getStar();
                s.setStar(Math.min(5, star + 1));
                if (s.getItemLevel() == null || level > s.getItemLevel()) s.setItemLevel(level);
                skills.updateById(s);
                gained = item.toMap(s.getStar(), s.getItemLevel());
                gained.put("upgrade", true);
            } else if (skills.selectCount(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PetSkill>()
                    .eq("pet_id", petId)) >= 4) {
                grantPoints(petId, 50);
                return null;
            } else {
                PetSkill s = new PetSkill();
                s.setPetId(petId);
                s.setCode(item.code);
                s.setName(item.name);
                s.setType(item.type);
                s.setItemLevel(level);
                s.setStar(0);
                s.setEquipped(0);
                skills.insert(s);
                gained = item.toMap(0, level);
            }
        }
        gained.put("source", source);
        event(petId, "gear_drop:" + source, gained.get("name") + " Lv" + level, null);
        return gained;
    }

    private void grantPoints(Long petId, int points) {
        Pet p = require(petId);
        p.setPoints((p.getPoints() == null ? 0 : p.getPoints()) + points);
        pets.updateById(p);
        syncRanking(petId);
    }

    private boolean firstCleared(Long petId, String dungeonCode) {
        return !events.selectList(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PetEventLog>()
                .eq("pet_id", petId).eq("action", "dungeon_first:" + dungeonCode)).isEmpty();
    }

    private void syncRanking(Long petId) {
        Pet pet = require(petId);
        PetRankingSnapshot existing = ranking.selectById(petId);
        PetRankingSnapshot snap = existing == null ? new PetRankingSnapshot() : existing;
        snap.setPetId(petId);
        snap.setPower(powerOf(petId));
        snap.setWins(pet.getWins());
        snap.setPoints(pet.getPoints());
        if (existing == null) {
            ranking.insert(snap);
        } else {
            ranking.updateById(snap);
        }
    }

    private String toJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            return "{}";
        }
    }

    private Object parse(String text) {
        if (text == null || text.isEmpty()) return null;
        try {
            return json.readValue(text, Object.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static String maskEmail(String name) {
        if (name == null) return "";
        int at = name.indexOf('@');
        if (at <= 2) return name;
        return name.substring(0, 2) + "***" + name.substring(at);
    }
}
