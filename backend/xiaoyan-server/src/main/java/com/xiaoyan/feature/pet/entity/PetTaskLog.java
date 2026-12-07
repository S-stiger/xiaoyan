package com.xiaoyan.feature.pet.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/** AI 任务：目标由外部 AI 通过 set_goal 回写。 */
@TableName("pet_task_log")
public class PetTaskLog {

    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField("pet_id")
    private Long petId;
    @TableField("goal_text")
    private String goalText;
    @TableField("target_json")
    private String targetJson;
    private String status;
    @TableField("progress_json")
    private String progressJson;
    @TableField("created_at")
    private LocalDateTime createdAt;
    @TableField("updated_at")
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getPetId() { return petId; }
    public void setPetId(Long petId) { this.petId = petId; }
    public String getGoalText() { return goalText; }
    public void setGoalText(String v) { this.goalText = v; }
    public String getTargetJson() { return targetJson; }
    public void setTargetJson(String v) { this.targetJson = v; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getProgressJson() { return progressJson; }
    public void setProgressJson(String v) { this.progressJson = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime t) { this.createdAt = t; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime t) { this.updatedAt = t; }
}
