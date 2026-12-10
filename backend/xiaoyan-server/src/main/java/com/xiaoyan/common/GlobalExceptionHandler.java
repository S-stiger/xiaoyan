package com.xiaoyan.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaoyan.feature.pet.mcp.McpErrors;
import com.xiaoyan.feature.slot.agent.mcp.SlotMcpErrors;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/** 统一异常出口，始终返回 ApiResponse，便于前端只判断 code。 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private final ObjectMapper json;

    public GlobalExceptionHandler(ObjectMapper json) {
        this.json = json;
    }

    @ExceptionHandler(BusinessException.class)
    public ApiResponse<Void> business(BusinessException e) {
        return ApiResponse.fail(e.getCode(), e.getMessage());
    }

    /**
     * MCP 业务错误不能用 500 表达，否则客户端只会显示"服务异常"，掩盖真实的
     * 凭证/租约/限频问题。映射成语义化的 HTTP 状态，并把业务码放进响应体。
     */
    /**
     * MCP 鉴权错误必须直接写响应，不能走返回对象让 Spring 做内容协商。
     * SSE 端点 produces=text/event-stream，MCP 客户端 Accept 也只收该类型；
     * 若异常处理器返回 JSON 对象，Spring 找不到可写 converter，会抛
     * HttpMediaTypeNotAcceptableException，客户端最终只看到 500 且 body 为空，
     * 误判成"服务挂了"。直接写死 application/json + UTF-8 绕过协商，
     * 让客户端拿到真实状态码（401/409/429）和中文原因。
     */
    @ExceptionHandler(McpErrors.McpException.class)
    public void mcp(McpErrors.McpException e, HttpServletResponse response) throws IOException {
        HttpStatus status;
        switch (e.code()) {
            case McpErrors.INVALID_CREDENTIAL:
            case McpErrors.PET_NOT_FOUND:
                status = HttpStatus.UNAUTHORIZED;
                break;
            case McpErrors.LEASE:
            case McpErrors.IDEM_CONFLICT:
                status = HttpStatus.CONFLICT;
                break;
            case McpErrors.RATE:
                status = HttpStatus.TOO_MANY_REQUESTS;
                break;
            default:
                status = HttpStatus.BAD_REQUEST;
        }
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(json.writeValueAsString(ApiResponse.fail(e.code(), e.getMessage())));
    }

    /** 老虎机 MCP 与宠物同理：直接写响应，绕开 text/event-stream 的内容协商。 */
    @ExceptionHandler(SlotMcpErrors.SlotMcpException.class)
    public void slotMcp(SlotMcpErrors.SlotMcpException e, HttpServletResponse response) throws IOException {
        HttpStatus status;
        switch (e.code()) {
            case SlotMcpErrors.INVALID_CREDENTIAL:
                status = HttpStatus.UNAUTHORIZED;
                break;
            case SlotMcpErrors.LEASE:
            case SlotMcpErrors.IDEM_CONFLICT:
                status = HttpStatus.CONFLICT;
                break;
            case SlotMcpErrors.RATE:
                status = HttpStatus.TOO_MANY_REQUESTS;
                break;
            default:
                status = HttpStatus.BAD_REQUEST;
        }
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(json.writeValueAsString(ApiResponse.fail(e.code(), e.getMessage())));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ApiResponse<Void> invalid(MethodArgumentNotValidException e) {
        FieldError first = e.getBindingResult().getFieldError();
        String message = first == null ? "参数错误" : first.getField() + " " + first.getDefaultMessage();
        return ApiResponse.fail(400, message);
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public ApiResponse<Void> unexpected(Exception e) {
        return ApiResponse.fail(500, "服务异常，请稍后重试");
    }
}
