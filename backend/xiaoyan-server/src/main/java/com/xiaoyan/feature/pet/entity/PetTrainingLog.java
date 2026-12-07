package com.xiaoyan.feature.pet.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 历练记录。 */
@TableName("pet_training_log")
public class PetTrainingLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField("pet_id")
    private Long petId;
    private String project;
    @TableField("dungeon_code")
    private String dungeonCode;
    @TableField("stamina_cost")
    private Integer staminaCost;
    @TableField("exp_gain")
    private Integer expGain;
    @TableField("attr_gain_json")
    private String attrGainJson;
    @TableField("reward_json")
    private String rewardJson;
    @TableField("created_at")
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getPetId() { return petId; }
    public void setPetId(Long petId) { this.petId = petId; }
    public String getProject() { return project; }
    public void setProject(String project) { this.project = project; }
    public String getDungeonCode() { return dungeonCode; }
    public void setDungeonCode(String v) { this.dungeonCode = v; }
    public Integer getStaminaCost() { return staminaCost; }
    public void setStaminaCost(Integer v) { this.staminaCost = v; }
    public Integer getExpGain() { return expGain; }
    public void setExpGain(Integer v) { this.expGain = v; }
    public String getAttrGainJson() { return attrGainJson; }
    public void setAttrGainJson(String v) { this.attrGainJson = v; }
    public String getRewardJson() { return rewardJson; }
    public void setRewardJson(String v) { this.rewardJson = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime t) { this.createdAt = t; }
}
