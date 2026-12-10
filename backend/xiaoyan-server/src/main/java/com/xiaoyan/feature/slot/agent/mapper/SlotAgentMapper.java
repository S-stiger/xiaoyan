package com.xiaoyan.feature.slot.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.xiaoyan.feature.slot.agent.entity.SlotAgentKey;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/** 老虎机托管凭证读写。 */
@Mapper
public interface SlotAgentMapper extends BaseMapper<SlotAgentKey> {

    @Select("SELECT * FROM slot_agent_key WHERE token_hash = #{hash} AND status = 'ACTIVE'")
    SlotAgentKey byHash(@Param("hash") String hash);

    @Select("SELECT * FROM slot_agent_key WHERE user_id = #{userId} AND status = 'ACTIVE' ORDER BY id DESC LIMIT 1")
    SlotAgentKey activeByUser(@Param("userId") Long userId);

    /**
     * 续租约（仅作"最近活动"标记）：按凭证 id 更新，不做会话互斥。
     * 同一 token 就是同一个智能体，重连/多会话直接接管；数据正确性由幂等键与原子扣分保证。
     */
    @Update("UPDATE slot_agent_key SET lease_owner = #{owner}, lease_until = #{until} "
            + "WHERE id = #{id} AND status = 'ACTIVE'")
    int acquireLease(@Param("id") Long id, @Param("owner") String owner,
                     @Param("until") LocalDateTime until);

    @Update("UPDATE slot_agent_key SET lease_owner = NULL, lease_until = NULL WHERE id = #{id}")
    int releaseLease(@Param("id") Long id);

    @Update("UPDATE slot_agent_key SET status = 'REVOKED', revoked_at = NOW(), "
            + "lease_owner = NULL, lease_until = NULL WHERE user_id = #{userId} AND status = 'ACTIVE'")
    int revokeAll(@Param("userId") Long userId);
}
