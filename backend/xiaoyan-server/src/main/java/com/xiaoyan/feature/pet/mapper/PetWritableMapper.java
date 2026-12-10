package com.xiaoyan.feature.pet.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.xiaoyan.feature.pet.entity.*;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** 宠物业务表的读写 Mapper 集合（无自定义 SQL 的放同一文件，按实体粒度导出）。 */
public final class PetWritableMapper {

    private PetWritableMapper() {
    }

    @Mapper
    public interface Attributes extends BaseMapper<PetAttributes> {
    }

    @Mapper
    public interface Weapons extends BaseMapper<PetWeapon> {
        @Select("SELECT * FROM pet_weapon WHERE pet_id = #{petId} AND equipped = 1")
        List<PetWeapon> equipped(@org.apache.ibatis.annotations.Param("petId") Long petId);
    }

    @Mapper
    public interface Skills extends BaseMapper<PetSkill> {
        @Select("SELECT * FROM pet_skill WHERE pet_id = #{petId} AND equipped = 1")
        List<PetSkill> equipped(@org.apache.ibatis.annotations.Param("petId") Long petId);
    }

    @Mapper
    public interface Battles extends BaseMapper<PetBattleLog> {
        @Select("SELECT * FROM pet_battle_log WHERE pet_id = #{petId} "
                + "AND (#{mode} = 'ALL' OR mode = #{mode}) ORDER BY id DESC LIMIT #{limit}")
        List<PetBattleLog> recent(@org.apache.ibatis.annotations.Param("petId") Long petId,
                                  @org.apache.ibatis.annotations.Param("mode") String mode,
                                  @org.apache.ibatis.annotations.Param("limit") int limit);

        @Select("SELECT * FROM pet_battle_log WHERE pet_id = #{petId} "
                + "AND status IN ('RUNNING','SETTLING') ORDER BY id DESC LIMIT 1")
        PetBattleLog active(@org.apache.ibatis.annotations.Param("petId") Long petId);

        /** 抢占结算权：并发查询只有一方能拿到 1，避免重复发奖。 */
        @Update("UPDATE pet_battle_log SET status = 'SETTLING' WHERE id = #{id} AND status = 'RUNNING'")
        int markSettling(@org.apache.ibatis.annotations.Param("id") Long id);

        @Update("UPDATE pet_battle_log SET status = 'FINISHED', result = #{result}, "
                + "rounds_json = #{roundsJson}, exp_gain = #{expGain}, points_gain = #{pointsGain}, "
                + "power_after = #{powerAfter}, finished_at = NOW(), reward_json = #{rewardJson} "
                + "WHERE id = #{id} AND status = 'SETTLING'")
        int finish(@org.apache.ibatis.annotations.Param("id") Long id,
                   @org.apache.ibatis.annotations.Param("result") String result,
                   @org.apache.ibatis.annotations.Param("roundsJson") String roundsJson,
                   @org.apache.ibatis.annotations.Param("expGain") Integer expGain,
                   @org.apache.ibatis.annotations.Param("pointsGain") Integer pointsGain,
                   @org.apache.ibatis.annotations.Param("powerAfter") Integer powerAfter,
                   @org.apache.ibatis.annotations.Param("rewardJson") String rewardJson);
    }

    @Mapper
    public interface Trainings extends BaseMapper<PetTrainingLog> {
    }

    @Mapper
    public interface Tasks extends BaseMapper<PetTaskLog> {
        @Select("SELECT * FROM pet_task_log WHERE pet_id = #{petId} ORDER BY id DESC")
        List<PetTaskLog> all(@org.apache.ibatis.annotations.Param("petId") Long petId);

        @Update("UPDATE pet_task_log SET status = 'SUPERSEDED', updated_at = NOW() "
                + "WHERE pet_id = #{petId} AND status = 'RUNNING'")
        int supersedeRunning(@org.apache.ibatis.annotations.Param("petId") Long petId);
    }

    @Mapper
    public interface DailyQuests extends BaseMapper<PetDailyQuest> {
        @Select("SELECT * FROM pet_daily_quest WHERE pet_id = #{petId} "
                + "AND quest_date = #{date} ORDER BY id")
        List<PetDailyQuest> ofDate(@org.apache.ibatis.annotations.Param("petId") Long petId,
                                   @org.apache.ibatis.annotations.Param("date") String date);
    }

    @Mapper
    public interface AgentKeys extends BaseMapper<PetAgentKey> {
        @Select("SELECT * FROM pet_agent_key WHERE token_hash = #{hash} AND status = 'ACTIVE'")
        PetAgentKey byHash(@org.apache.ibatis.annotations.Param("hash") String hash);

        @Select("SELECT * FROM pet_agent_key WHERE pet_id = #{petId} AND status = 'ACTIVE' ORDER BY id DESC LIMIT 1")
        PetAgentKey activeByPet(@org.apache.ibatis.annotations.Param("petId") Long petId);

        /** 显式清租约：updateById 默认跳过 null 字段，不能用来释放租约。 */
        @org.apache.ibatis.annotations.Update("UPDATE pet_agent_key SET lease_owner = NULL, lease_until = NULL WHERE id = #{id}")
        int releaseLease(@org.apache.ibatis.annotations.Param("id") Long id);

        @Update("UPDATE pet_agent_key SET status = 'REVOKED', revoked_at = NOW(), "
                + "lease_owner = NULL, lease_until = NULL WHERE pet_id = #{petId} AND status = 'ACTIVE'")
        int revokeAll(@org.apache.ibatis.annotations.Param("petId") Long petId);
    }

    @Mapper
    public interface Ranking extends BaseMapper<PetRankingSnapshot> {
    }

    @Mapper
    public interface Events extends BaseMapper<PetEventLog> {
        @Select("SELECT * FROM pet_event_log WHERE pet_id = #{petId} ORDER BY id DESC LIMIT #{limit}")
        List<PetEventLog> recent(@org.apache.ibatis.annotations.Param("petId") Long petId,
                                 @org.apache.ibatis.annotations.Param("limit") int limit);
    }

    @Mapper
    public interface Idempotency extends BaseMapper<PetAgentIdempotency> {
    }

    @Mapper
    public interface DailyCounters extends BaseMapper<PetAgentDailyCounter> {
        @Update("INSERT INTO pet_agent_daily_counter(pet_id, action, stat_date, used) "
                + "VALUES(#{petId}, #{action}, #{date}, 1) ON DUPLICATE KEY UPDATE used = used + 1")
        int increment(@org.apache.ibatis.annotations.Param("petId") Long petId,
                      @org.apache.ibatis.annotations.Param("action") String action,
                      @org.apache.ibatis.annotations.Param("date") String date);

        @Select("SELECT used FROM pet_agent_daily_counter WHERE pet_id = #{petId} "
                + "AND action = #{action} AND stat_date = #{date}")
        Integer used(@org.apache.ibatis.annotations.Param("petId") Long petId,
                     @org.apache.ibatis.annotations.Param("action") String action,
                     @org.apache.ibatis.annotations.Param("date") String date);
    }
}
