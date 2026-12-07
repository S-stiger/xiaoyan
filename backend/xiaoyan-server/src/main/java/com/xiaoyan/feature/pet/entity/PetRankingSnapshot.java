package com.xiaoyan.feature.pet.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/** 排行榜快照：战力/胜场/积分随战斗更新。 */
@TableName("pet_ranking_snapshot")
public class PetRankingSnapshot {

    @TableId
    private Long petId;
    @TableField("rank_no")
    private Integer rankNo;
    private Integer power;
    private Integer wins;
    private Integer points;

    public Long getPetId() { return petId; }
    public void setPetId(Long petId) { this.petId = petId; }
    public Integer getRankNo() { return rankNo; }
    public void setRankNo(Integer v) { this.rankNo = v; }
    public Integer getPower() { return power; }
    public void setPower(Integer power) { this.power = power; }
    public Integer getWins() { return wins; }
    public void setWins(Integer wins) { this.wins = wins; }
    public Integer getPoints() { return points; }
    public void setPoints(Integer points) { this.points = points; }
}
