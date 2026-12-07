package com.xiaoyan.feature.pet.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 自动战斗战报。 */
@TableName("pet_battle_log")
public class PetBattleLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField("pet_id")
    private Long petId;
    private String mode;
    @TableField("opponent_ref")
    private String opponentRef;
    @TableField("opponent_name")
    private String opponentName;
    private String result;
    @TableField("rounds_json")
    private String roundsJson;
    @TableField("exp_gain")
    private Integer expGain;
    @TableField("points_gain")
    private Integer pointsGain;
    @TableField("power_before")
    private Integer powerBefore;
    @TableField("power_after")
    private Integer powerAfter;
    @TableField("created_at")
    private LocalDateTime createdAt;
    private String status;
    @TableField("started_at")
    private LocalDateTime startedAt;
    @TableField("ready_at")
    private LocalDateTime readyAt;
    @TableField("finished_at")
    private LocalDateTime finishedAt;
    @TableField("pending_json")
    private String pendingJson;
    @TableField("reward_json")
    private String rewardJson;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getPetId() { return petId; }
    public void setPetId(Long petId) { this.petId = petId; }
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public String getOpponentRef() { return opponentRef; }
    public void setOpponentRef(String v) { this.opponentRef = v; }
    public String getOpponentName() { return opponentName; }
    public void setOpponentName(String v) { this.opponentName = v; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    public String getRoundsJson() { return roundsJson; }
    public void setRoundsJson(String v) { this.roundsJson = v; }
    public Integer getExpGain() { return expGain; }
    public void setExpGain(Integer v) { this.expGain = v; }
    public Integer getPointsGain() { return pointsGain; }
    public void setPointsGain(Integer v) { this.pointsGain = v; }
    public Integer getPowerBefore() { return powerBefore; }
    public void setPowerBefore(Integer v) { this.powerBefore = v; }
    public Integer getPowerAfter() { return powerAfter; }
    public void setPowerAfter(Integer v) { this.powerAfter = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime t) { this.createdAt = t; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getReadyAt() { return readyAt; }
    public void setReadyAt(LocalDateTime readyAt) { this.readyAt = readyAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
    public String getPendingJson() { return pendingJson; }
    public void setPendingJson(String pendingJson) { this.pendingJson = pendingJson; }
    public String getRewardJson() { return rewardJson; }
    public void setRewardJson(String rewardJson) { this.rewardJson = rewardJson; }
}
