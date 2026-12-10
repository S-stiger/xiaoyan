-- Flyway V7：老虎机 AI 托管凭证
-- 只存凭证与租约；亏损提示线仅用于 AI 提示词，不做任何服务端额度校验。

CREATE TABLE IF NOT EXISTS `slot_agent_key` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `user_id` BIGINT NOT NULL COMMENT '关联 user.id，一个账号一条托管凭证',
  `token_hash` CHAR(64) NOT NULL COMMENT '凭证 SHA-256，鉴权查找',
  `token_enc` VARCHAR(256) NOT NULL DEFAULT '' COMMENT 'AES-GCM 加密的完整凭证',
  `masked_token` VARCHAR(32) NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/REVOKED',
  `loss_hint` INT NOT NULL DEFAULT 100 COMMENT '给 AI 的亏损提示线，仅提示词使用，不参与校验',
  `lease_owner` VARCHAR(64) DEFAULT NULL,
  `lease_until` DATETIME DEFAULT NULL,
  `last_used_at` DATETIME DEFAULT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `revoked_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_slot_agent_token` (`token_hash`),
  KEY `idx_slot_agent_user` (`user_id`)
);
