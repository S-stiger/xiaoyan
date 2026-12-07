package com.xiaoyan.feature.pet.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 宠物主表：一个账号一只。 */
@TableName("pet")
public class Pet {

    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField("owner_id")
    private Long ownerId;
    private String name;
    private String species;
    private Integer level;
    private Long exp;
    private String title;
    private Integer stamina;
    @TableField("stamina_updated_at")
    private LocalDateTime staminaUpdatedAt;
    @TableField("rest_left_today")
    private Integer restLeftToday;
    @TableField("reset_date")
    private String resetDate;
    private Integer points;
    private Integer wins;
    private Integer losses;
    @TableField("battle_streak")
    private Integer battleStreak;
    @TableField("battle_count")
    private Integer battleCount;
    private String status;
    @TableField("last_action_at")
    private LocalDateTime lastActionAt;
    @TableField("created_at")
    private LocalDateTime createdAt;
    @TableField("updated_at")
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getOwnerId() { return ownerId; }
    public void setOwnerId(Long ownerId) { this.ownerId = ownerId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getSpecies() { return species; }
    public void setSpecies(String species) { this.species = species; }
    public Integer getLevel() { return level; }
    public void setLevel(Integer level) { this.level = level; }
    public Long getExp() { return exp; }
    public void setExp(Long exp) { this.exp = exp; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Integer getStamina() { return stamina; }
    public void setStamina(Integer stamina) { this.stamina = stamina; }
    public LocalDateTime getStaminaUpdatedAt() { return staminaUpdatedAt; }
    public void setStaminaUpdatedAt(LocalDateTime t) { this.staminaUpdatedAt = t; }
    public Integer getRestLeftToday() { return restLeftToday; }
    public void setRestLeftToday(Integer n) { this.restLeftToday = n; }
    public String getResetDate() { return resetDate; }
    public void setResetDate(String s) { this.resetDate = s; }
    public Integer getPoints() { return points; }
    public void setPoints(Integer points) { this.points = points; }
    public Integer getWins() { return wins; }
    public void setWins(Integer wins) { this.wins = wins; }
    public Integer getLosses() { return losses; }
    public void setLosses(Integer losses) { this.losses = losses; }
    public Integer getBattleStreak() { return battleStreak; }
    public void setBattleStreak(Integer n) { this.battleStreak = n; }
    public Integer getBattleCount() { return battleCount; }
    public void setBattleCount(Integer n) { this.battleCount = n; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getLastActionAt() { return lastActionAt; }
    public void setLastActionAt(LocalDateTime t) { this.lastActionAt = t; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime t) { this.createdAt = t; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime t) { this.updatedAt = t; }
}
