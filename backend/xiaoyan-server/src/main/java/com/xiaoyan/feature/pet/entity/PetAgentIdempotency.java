package com.xiaoyan.feature.pet.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** MCP 写操作的 24 小时幂等记录。 */
@TableName("pet_agent_idempotency")
public class PetAgentIdempotency {

    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField("pet_id")
    private Long petId;
    @TableField("token_hash")
    private String tokenHash;
    @TableField("tool_name")
    private String toolName;
    @TableField("idem_key")
    private String idemKey;
    @TableField("request_hash")
    private String requestHash;
    @TableField("response_json")
    private String responseJson;
    @TableField("expires_at")
    private LocalDateTime expiresAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getPetId() { return petId; }
    public void setPetId(Long petId) { this.petId = petId; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String v) { this.tokenHash = v; }
    public String getToolName() { return toolName; }
    public void setToolName(String v) { this.toolName = v; }
    public String getIdemKey() { return idemKey; }
    public void setIdemKey(String v) { this.idemKey = v; }
    public String getRequestHash() { return requestHash; }
    public void setRequestHash(String v) { this.requestHash = v; }
    public String getResponseJson() { return responseJson; }
    public void setResponseJson(String v) { this.responseJson = v; }
    public LocalDateTime getExpiresAt() { return expiresAt; }
    public void setExpiresAt(LocalDateTime v) { this.expiresAt = v; }
}
