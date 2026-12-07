package com.xiaoyan.feature.pet.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** MCP 托管凭证与租约。 */
@TableName("pet_agent_key")
public class PetAgentKey {

    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField("pet_id")
    private Long petId;
    @TableField("token_hash")
    private String tokenHash;
    @TableField("token_enc")
    private String tokenEnc;
    @TableField("masked_token")
    private String maskedToken;
    private String status;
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
    public Long getPetId() { return petId; }
    public void setPetId(Long petId) { this.petId = petId; }
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String v) { this.tokenHash = v; }
    public String getTokenEnc() { return tokenEnc; }
    public void setTokenEnc(String v) { this.tokenEnc = v; }
    public String getMaskedToken() { return maskedToken; }
    public void setMaskedToken(String v) { this.maskedToken = v; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getLeaseOwner() { return leaseOwner; }
    public void setLeaseOwner(String v) { this.leaseOwner = v; }
    public LocalDateTime getLeaseUntil() { return leaseUntil; }
    public void setLeaseUntil(LocalDateTime v) { this.leaseUntil = v; }
    public LocalDateTime getLastUsedAt() { return lastUsedAt; }
    public void setLastUsedAt(LocalDateTime v) { this.lastUsedAt = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime v) { this.createdAt = v; }
    public LocalDateTime getRevokedAt() { return revokedAt; }
    public void setRevokedAt(LocalDateTime v) { this.revokedAt = v; }
}
