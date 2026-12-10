package com.xiaoyan.feature.slot.agent.mcp;

/** 老虎机 MCP 错误码：鉴权/幂等/租约/限频/参数，不做额度或熔断类错误。 */
public final class SlotMcpErrors {

    private SlotMcpErrors() {
    }

    public static final int INVALID_CREDENTIAL = 40001;
    public static final int ILLEGAL = 40006;
    public static final int IDEM_CONFLICT = 40901;
    public static final int LEASE = 40902;
    public static final int RATE = 42901;

    public static final class SlotMcpException extends RuntimeException {
        private final int code;

        public SlotMcpException(int code, String message) {
            super(message);
            this.code = code;
        }

        public int code() {
            return code;
        }
    }

    public static SlotMcpException fail(int code, String message) {
        return new SlotMcpException(code, message);
    }
}
