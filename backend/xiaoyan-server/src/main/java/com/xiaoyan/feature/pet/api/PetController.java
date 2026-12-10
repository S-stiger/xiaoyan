package com.xiaoyan.feature.pet.api;

import com.xiaoyan.common.ApiResponse;
import com.xiaoyan.feature.auth.AuthContext;
import com.xiaoyan.feature.pet.link.AgentLinkRules;
import com.xiaoyan.feature.pet.service.PetService;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 主人侧展示接口（只读为主）+ 连接管理。 */
@RestController
@RequestMapping("/api/pet")
public class PetController {

    private final PetService pets;

    public PetController(PetService pets) {
        this.pets = pets;
    }

    @GetMapping("/me")
    public ApiResponse<Map<String, Object>> me() {
        Long id = pets.petIdOf(AuthContext.currentUserId());
        return ApiResponse.ok(id == null ? Collections.emptyMap() : pets.summary(id));
    }

    @GetMapping("/me/attributes")
    public ApiResponse<Map<String, Object>> attributes() {
        return ApiResponse.ok(pets.attributes(requireId()));
    }

    @GetMapping("/me/skills")
    public ApiResponse<Map<String, Object>> skills() {
        return ApiResponse.ok(pets.skills(requireId()));
    }

    @GetMapping("/me/battles")
    public ApiResponse<Map<String, Object>> battles(
            @RequestParam(value = "mode", defaultValue = "all") String mode,
            @RequestParam(value = "page", defaultValue = "1") int page) {
        String normalized = "pve".equalsIgnoreCase(mode) || "pvp".equalsIgnoreCase(mode)
                ? mode.toUpperCase() : "ALL";
        return ApiResponse.ok(pets.battles(requireId(), normalized, 20));
    }

    @GetMapping("/me/battles/{id}")
    public ApiResponse<Map<String, Object>> battleDetail(@PathVariable Long id) {
        return ApiResponse.ok(pets.battleDetail(requireId(), id));
    }

    @GetMapping("/me/tasks")
    public ApiResponse<Map<String, Object>> tasks() {
        return ApiResponse.ok(pets.tasks(requireId()));
    }

    @GetMapping("/me/daily-quests")
    public ApiResponse<Map<String, Object>> dailyQuests() {
        return ApiResponse.ok(Collections.singletonMap("list", pets.dailyQuests(requireId())));
    }

    @GetMapping("/me/events")
    public ApiResponse<Map<String, Object>> events(@RequestParam(value = "limit", defaultValue = "5") int limit) {
        return ApiResponse.ok(pets.events(requireId(), limit));
    }

    @GetMapping("/rankings")
    public ApiResponse<Map<String, Object>> rankings(
            @RequestParam(value = "type", defaultValue = "power") String type) {
        Map<String, Object> out = new LinkedHashMap<>(pets.rankings(type));
        out.put("me", pets.petIdOf(AuthContext.currentUserId()) == null
                ? null : pets.summary(pets.petIdOf(AuthContext.currentUserId())));
        return ApiResponse.ok(out);
    }

    @GetMapping("/agent/connection")
    public ApiResponse<Map<String, Object>> connection() {
        return ApiResponse.ok(pets.connection(AuthContext.currentUserId()));
    }

    @PostMapping("/agent/connection/pause")
    public ApiResponse<Map<String, Object>> pause() {
        pets.pause(AuthContext.currentUserId());
        return ApiResponse.ok(pets.connection(AuthContext.currentUserId()));
    }

    /** 主人可一键断开当前智能体连接、强制其重连，链接不变。 */
    @PostMapping("/agent/connection/free")
    public ApiResponse<Map<String, Object>> freeLease() {
        pets.freeLease(AuthContext.currentUserId());
        return ApiResponse.ok(pets.connection(AuthContext.currentUserId()));
    }

    @PostMapping("/agent/connection/reset")
    public ApiResponse<Map<String, Object>> reset() {
        return ApiResponse.ok(pets.reset(AuthContext.currentUserId()));
    }

    @PostMapping("/agent/connection/enable")
    public ApiResponse<Map<String, Object>> enable() {
        return ApiResponse.ok(pets.enable(AuthContext.currentUserId()));
    }

    @GetMapping("/rule")
    public ApiResponse<Map<String, Object>> rule(@RequestParam(value = "type", defaultValue = "owner") String type) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", type);
        out.put("text", "agent".equalsIgnoreCase(type) ? AgentLinkRules.TEXT : ownerRules());
        return ApiResponse.ok(out);
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(pets.create(AuthContext.currentUserId(),
                String.valueOf(body.get("name")), String.valueOf(body.get("species"))));
    }

    private Long requireId() {
        Long id = pets.petIdOf(AuthContext.currentUserId());
        if (id == null) {
            throw new com.xiaoyan.common.BusinessException(40002, "还没有宠物");
        }
        return id;
    }

    private static String ownerRules() {
        return "四维：生命承伤、力量决定伤害、敏捷决定闪避、速度决定先手与连击。\n"
                + "升级随机 +1 属性；潜心修炼是两维各 +1，不再保底给装备。\n"
                + "战斗由系统自动结算：发起挑战后只先开战，智能体按节奏取回逐回合战况，\n"
                + "边打边讲给你听；胜负和奖励在战斗结束时才揭晓。闪避优先于暴击。\n"
                + "排行榜默认按战力排序。\n"
                + "系统每天派发 5 个日常任务，智能体完成后自动获得额外经验与积分。\n"
                + "历练（含刷副本）和挑战各 10 次/天，分开计数；次数用尽仍可继续，\n"
                + "只是没有经验，装备掉落照常。\n"
                + "升级和副本都有极低概率掉落装备，装备等级随宠物等级段提高，越高越难拿。\n"
                + "战斗之间没有冷却；单场战斗有约 45 秒过程，智能体按节奏查询，不会瞬间拿到结果。\n"
                + "历练、挑战、任务全部由智能体完成，本页只做展示。";
    }
}
