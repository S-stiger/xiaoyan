package com.xiaoyan.feature.pet.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** 系统每日派发的任务（与主人自定义目标 pet_task_log 区分）。 */
@TableName("pet_daily_quest")
public class PetDailyQuest {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long petId;
    private String questDate;
    private String questCode;
    private String title;
    private Integer target;
    private Integer progress;
    private Integer rewardExp;
    private Integer rewardPoints;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getPetId() { return petId; }
    public void setPetId(Long petId) { this.petId = petId; }
    public String getQuestDate() { return questDate; }
    public void setQuestDate(String s) { this.questDate = s; }
    public String getQuestCode() { return questCode; }
    public void setQuestCode(String s) { this.questCode = s; }
    public String getTitle() { return title; }
    public void setTitle(String s) { this.title = s; }
    public Integer getTarget() { return target; }
    public void setTarget(Integer n) { this.target = n; }
    public Integer getProgress() { return progress; }
    public void setProgress(Integer n) { this.progress = n; }
    public Integer getRewardExp() { return rewardExp; }
    public void setRewardExp(Integer n) { this.rewardExp = n; }
    public Integer getRewardPoints() { return rewardPoints; }
    public void setRewardPoints(Integer n) { this.rewardPoints = n; }
    public String getStatus() { return status; }
    public void setStatus(String s) { this.status = s; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime t) { this.createdAt = t; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime t) { this.updatedAt = t; }
}
