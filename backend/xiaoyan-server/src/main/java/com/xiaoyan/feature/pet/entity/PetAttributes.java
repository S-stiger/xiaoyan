package com.xiaoyan.feature.pet.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 四维基础值与升级状态。 */
@TableName("pet_attributes")
public class PetAttributes {

    @TableId
    private Long petId;
    @TableField("life_base")
    private Integer lifeBase;
    @TableField("strength_base")
    private Integer strengthBase;
    @TableField("agility_base")
    private Integer agilityBase;
    @TableField("speed_base")
    private Integer speedBase;
    @TableField("deep_focus")
    private Integer deepFocus;
    @TableField("guarantee_next")
    private Integer guaranteeNext;
    @TableField("state_json")
    private String stateJson;
    @TableField("updated_at")
    private LocalDateTime updatedAt;

    public Long getPetId() { return petId; }
    public void setPetId(Long petId) { this.petId = petId; }
    public Integer getLifeBase() { return lifeBase; }
    public void setLifeBase(Integer v) { this.lifeBase = v; }
    public Integer getStrengthBase() { return strengthBase; }
    public void setStrengthBase(Integer v) { this.strengthBase = v; }
    public Integer getAgilityBase() { return agilityBase; }
    public void setAgilityBase(Integer v) { this.agilityBase = v; }
    public Integer getSpeedBase() { return speedBase; }
    public void setSpeedBase(Integer v) { this.speedBase = v; }
    public Integer getDeepFocus() { return deepFocus; }
    public void setDeepFocus(Integer v) { this.deepFocus = v; }
    public Integer getGuaranteeNext() { return guaranteeNext; }
    public void setGuaranteeNext(Integer v) { this.guaranteeNext = v; }
    public String getStateJson() { return stateJson; }
    public void setStateJson(String s) { this.stateJson = s; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime t) { this.updatedAt = t; }
}
