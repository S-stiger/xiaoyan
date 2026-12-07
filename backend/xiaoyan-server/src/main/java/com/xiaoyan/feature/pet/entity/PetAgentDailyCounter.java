package com.xiaoyan.feature.pet.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/** 每日动作次数计数（train/challenge/rest/单目标 pvp）。 */
@TableName("pet_agent_daily_counter")
public class PetAgentDailyCounter {

    private Long petId;
    private String action;
    @TableField("stat_date")
    private String statDate;
    private Integer used;

    public Long getPetId() { return petId; }
    public void setPetId(Long petId) { this.petId = petId; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getStatDate() { return statDate; }
    public void setStatDate(String v) { this.statDate = v; }
    public Integer getUsed() { return used; }
    public void setUsed(Integer used) { this.used = used; }
}
