package com.xiaoyan.feature.pet.mcp;

/** MCP 业务错误码，与 02/04 设计文档一致。 */
public final class McpErrors {

    private McpErrors() {
    }

    public static final int INVALID_CREDENTIAL = 40001;
    public static final int PET_NOT_FOUND = 40002;
    public static final int NO_STAMINA = 40003;
    public static final int LIMIT = 40004;
    public static final int TARGET = 40005;
    public static final int ILLEGAL = 40006;
    public static final int IDEM_CONFLICT = 40901;
    public static final int LEASE = 40902;
    public static final int RATE = 42901;
    public static final int INTERNAL = 50001;

    public static final class McpException extends RuntimeException {
        private final int code;

        public McpException(int code, String message) {
            super(message);
            this.code = code;
        }

        public int code() {
            return code;
        }
    }

    public static McpException fail(int code, String message) {
        return new McpException(code, message);
    }
}
