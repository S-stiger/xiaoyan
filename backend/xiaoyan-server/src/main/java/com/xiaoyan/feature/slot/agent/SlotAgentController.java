package com.xiaoyan.feature.slot.agent;

import com.xiaoyan.common.ApiResponse;
import com.xiaoyan.feature.auth.AuthContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 主人侧老虎机托管连接管理；AI 只能通过 MCP 工具操作账户。 */
@RestController
@RequestMapping("/api/laohuji/agent")
public class SlotAgentController {

    private final SlotAgentService service;

    public SlotAgentController(SlotAgentService service) {
        this.service = service;
    }

    @GetMapping("/connection")
    public ApiResponse<Map<String, Object>> connection() {
        return ApiResponse.ok(service.connection(AuthContext.currentUserId()));
    }

    @PostMapping("/connection/enable")
    public ApiResponse<Map<String, Object>> enable(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(service.enable(AuthContext.currentUserId(), lossHint(body)));
    }

    @PostMapping("/connection/pause")
    public ApiResponse<Map<String, Object>> pause(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(service.pause(AuthContext.currentUserId()));
    }

    /** 主人可一键断开当前智能体连接、强制其重连，链接不变。 */
    @PostMapping("/connection/free")
    public ApiResponse<Map<String, Object>> freeLease(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(service.freeLease(AuthContext.currentUserId()));
    }

    @PostMapping("/connection/reset")
    public ApiResponse<Map<String, Object>> reset(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(service.reset(AuthContext.currentUserId(), lossHint(body)));
    }

    @GetMapping("/report")
    public ApiResponse<Map<String, Object>> report() {
        return ApiResponse.ok(service.report(AuthContext.currentUserId()));
    }

    private static Integer lossHint(Map<String, Object> body) {
        if (body == null || !(body.get("lossHint") instanceof Number)) return null;
        return ((Number) body.get("lossHint")).intValue();
    }
}
