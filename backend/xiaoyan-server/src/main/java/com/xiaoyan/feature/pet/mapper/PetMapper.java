package com.xiaoyan.feature.pet.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.xiaoyan.feature.pet.entity.Pet;
import com.xiaoyan.feature.pet.entity.PetRankingSnapshot;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

@Mapper
public interface PetMapper extends BaseMapper<Pet> {

    /** 公开排行维度所需字段；owner 名称脱敏在 service 完成。 */
    @Select("SELECT p.id AS petId, p.name AS name, p.species AS species, p.title AS title, "
            + "p.level AS level, s.power AS power, s.wins AS wins, s.points AS points "
            + "FROM pet p LEFT JOIN pet_ranking_snapshot s ON s.pet_id = p.id "
            + "ORDER BY ${column} DESC, p.id ASC LIMIT 20")
    List<Map<String, Object>> ranking(@org.apache.ibatis.annotations.Param("column") String column);

    @Select("SELECT COUNT(*) FROM pet")
    int countAll();

    /** 原子恢复体力：按 14 分钟 1 点补齐，上限 100。 */
    @Update("UPDATE pet SET stamina = LEAST(100, stamina + TIMESTAMPDIFF(MINUTE, stamina_updated_at, NOW()) / 14), "
            + "stamina_updated_at = NOW() WHERE id = #{petId} "
            + "AND stamina < 100 AND TIMESTAMPDIFF(MINUTE, stamina_updated_at, NOW()) >= 14")
    int recoverStamina(@org.apache.ibatis.annotations.Param("petId") Long petId);

    /** 记录一次历练/挑战时间，用于行动冷却。 */
    @Update("UPDATE pet SET last_action_at = NOW() WHERE id = #{petId}")
    int markAction(@org.apache.ibatis.annotations.Param("petId") Long petId);

    @Update("UPDATE pet SET points = points + #{points}, wins = wins + #{wins}, "
            + "losses = losses + #{losses}, battle_streak = #{streak}, battle_count = battle_count + 1 WHERE id = #{petId}")
    int applyBattle(@org.apache.ibatis.annotations.Param("petId") Long petId,
                    @org.apache.ibatis.annotations.Param("points") int points,
                    @org.apache.ibatis.annotations.Param("wins") int wins,
                    @org.apache.ibatis.annotations.Param("losses") int losses,
                    @org.apache.ibatis.annotations.Param("streak") int streak);

    @Select("SELECT id, name, species, title, level, points, wins, losses FROM pet WHERE id = #{petId}")
    Map<String, Object> publicProfile(@org.apache.ibatis.annotations.Param("petId") Long petId);

    @Select("SELECT id FROM pet WHERE owner_id = #{ownerId}")
    Long findIdByOwner(@org.apache.ibatis.annotations.Param("ownerId") Long ownerId);
}
