package com.xiaoyan.feature.slot.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 老虎机 AI 托管凭证与租约；lossHint 只用于提示词，不做服务端校验。 */
@TableName("slot_agent_key")
public class SlotAgentKey {

    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField("user_id")
    private Long userId;
    @TableField("token_hash")
    private String tokenHash;
    @TableField("token_enc")
    private String tokenEnc;
    @TableField("masked_token")
    private String maskedToken;
    private String status;
    @TableField("loss_hint")
    private Integer lossHint;
    @TableField("lease_owner")
    private String leaseOwner;
    @TableField("lease_until")
    private LocalDateTime leaseUntil;
    @TableField("last_used_at")
    private LocalDateTime lastUsedAt;
    @TableField("created_at")
    private LocalDateTime createdAt;
    @TableField("revoked_at")
    private LocalDateTime revokedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String value) { this.tokenHash = value; }
    public String getTokenEnc() { return tokenEnc; }
    public void setTokenEnc(String value) { this.tokenEnc = value; }
    public String getMaskedToken() { return maskedToken; }
    public void setMaskedToken(String value) { this.maskedToken = value; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Integer getLossHint() { return lossHint; }
    public void setLossHint(Integer lossHint) { this.lossHint = lossHint; }
    public String getLeaseOwner() { return leaseOwner; }
    public void setLeaseOwner(String value) { this.leaseOwner = value; }
    public LocalDateTime getLeaseUntil() { return leaseUntil; }
    public void setLeaseUntil(LocalDateTime value) { this.leaseUntil = value; }
    public LocalDateTime getLastUsedAt() { return lastUsedAt; }
    public void setLastUsedAt(LocalDateTime value) { this.lastUsedAt = value; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime value) { this.createdAt = value; }
    public LocalDateTime getRevokedAt() { return revokedAt; }
    public void setRevokedAt(LocalDateTime value) { this.revokedAt = value; }
}
