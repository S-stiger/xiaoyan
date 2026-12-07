-- Flyway V3：宠物大乐斗（服务端权威成长/战斗/托管链接/MCP）
-- 遵循 V1 写法：MySQL 5.7 兼容、IF NOT EXISTS、utf8mb4 由库级字符集决定。

CREATE TABLE IF NOT EXISTS `pet` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `owner_id` BIGINT NOT NULL COMMENT '关联 user.id，一个账号一只宠物',
  `name` VARCHAR(32) NOT NULL COMMENT '宠物名字',
  `species` VARCHAR(32) NOT NULL COMMENT '原创形象/种族 code',
  `level` INT NOT NULL DEFAULT 1,
  `exp` BIGINT NOT NULL DEFAULT 0 COMMENT '当前等级内经验',
  `title` VARCHAR(32) NOT NULL DEFAULT '乐斗小菜',
  `stamina` INT NOT NULL DEFAULT 100,
  `stamina_updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `rest_left_today` INT NOT NULL DEFAULT 3,
  `reset_date` VARCHAR(10) DEFAULT NULL COMMENT 'rest_left_today 对应日期 yyyy-MM-dd',
  `points` INT NOT NULL DEFAULT 0 COMMENT '擂台/副本积分',
  `wins` INT NOT NULL DEFAULT 0,
  `losses` INT NOT NULL DEFAULT 0,
  `battle_streak` INT NOT NULL DEFAULT 0 COMMENT '连胜为正、连败为负',
  `battle_count` INT NOT NULL DEFAULT 0 COMMENT '累计战斗场次，用于状态大好',
  `status` VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pet_owner` (`owner_id`)
);

CREATE TABLE IF NOT EXISTS `pet_attributes` (
  `pet_id` BIGINT NOT NULL,
  `life_base` INT NOT NULL DEFAULT 65,
  `strength_base` INT NOT NULL DEFAULT 5,
  `agility_base` INT NOT NULL DEFAULT 5,
  `speed_base` INT NOT NULL DEFAULT 5,
  `deep_focus` TINYINT NOT NULL DEFAULT 0 COMMENT '1 本次升级为潜心修炼',
  `guarantee_next` TINYINT NOT NULL DEFAULT 0 COMMENT '1 下次升级必得武器或技能',
  `state_json` TEXT DEFAULT NULL COMMENT '状态大好/怒了/精力充沛等',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`pet_id`)
);

CREATE TABLE IF NOT EXISTS `pet_weapon` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `pet_id` BIGINT NOT NULL,
  `code` VARCHAR(32) NOT NULL,
  `name` VARCHAR(32) NOT NULL,
  `type` VARCHAR(16) NOT NULL COMMENT 'small/medium/large/thrown',
  `star` INT NOT NULL DEFAULT 0,
  `equipped` TINYINT NOT NULL DEFAULT 0,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_pet_weapon_pet` (`pet_id`)
);

CREATE TABLE IF NOT EXISTS `pet_skill` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `pet_id` BIGINT NOT NULL,
  `code` VARCHAR(32) NOT NULL,
  `name` VARCHAR(32) NOT NULL,
  `type` VARCHAR(16) NOT NULL COMMENT 'passive/active',
  `star` INT NOT NULL DEFAULT 0,
  `equipped` TINYINT NOT NULL DEFAULT 0,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_pet_skill_pet` (`pet_id`)
);

CREATE TABLE IF NOT EXISTS `pet_battle_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `pet_id` BIGINT NOT NULL,
  `mode` VARCHAR(8) NOT NULL COMMENT 'PVE/PVP',
  `opponent_ref` VARCHAR(64) NOT NULL COMMENT '副本 code 或目标 pet.id',
  `opponent_name` VARCHAR(64) NOT NULL,
  `result` VARCHAR(8) NOT NULL COMMENT 'WIN/LOSE',
  `rounds_json` TEXT NOT NULL,
  `exp_gain` INT NOT NULL DEFAULT 0,
  `points_gain` INT NOT NULL DEFAULT 0,
  `power_before` INT NOT NULL DEFAULT 0,
  `power_after` INT NOT NULL DEFAULT 0,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_pet_battle_pet_time` (`pet_id`, `created_at`)
);

CREATE TABLE IF NOT EXISTS `pet_training_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `pet_id` BIGINT NOT NULL,
  `project` VARCHAR(16) NOT NULL COMMENT 'dummy/dungeon/meditate',
  `dungeon_code` VARCHAR(32) DEFAULT NULL,
  `stamina_cost` INT NOT NULL DEFAULT 0,
  `exp_gain` INT NOT NULL DEFAULT 0,
  `attr_gain_json` TEXT DEFAULT NULL,
  `reward_json` TEXT DEFAULT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_pet_training_pet_time` (`pet_id`, `created_at`)
);

CREATE TABLE IF NOT EXISTS `pet_task_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `pet_id` BIGINT NOT NULL,
  `goal_text` VARCHAR(255) NOT NULL,
  `target_json` TEXT DEFAULT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'RUNNING' COMMENT 'RUNNING/DONE/SUPERSEDED',
  `progress_json` TEXT DEFAULT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_pet_task_pet` (`pet_id`, `status`)
);

CREATE TABLE IF NOT EXISTS `pet_agent_key` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `pet_id` BIGINT NOT NULL,
  `token_hash` CHAR(64) NOT NULL COMMENT '凭证 SHA-256，鉴权查找，唯一',
  `token_enc` VARCHAR(256) NOT NULL DEFAULT '' COMMENT 'AES-GCM 加密的完整凭证，用于展示托管链接',
  `masked_token` VARCHAR(32) NOT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/REVOKED',
  `lease_owner` VARCHAR(64) DEFAULT NULL COMMENT '当前租约 sessionId',
  `lease_until` DATETIME DEFAULT NULL,
  `last_used_at` DATETIME DEFAULT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `revoked_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pet_agent_token` (`token_hash`),
  KEY `idx_pet_agent_pet` (`pet_id`)
);

CREATE TABLE IF NOT EXISTS `pet_ranking_snapshot` (
  `pet_id` BIGINT NOT NULL,
  `rank_no` INT NOT NULL DEFAULT 0,
  `power` INT NOT NULL DEFAULT 0,
  `wins` INT NOT NULL DEFAULT 0,
  `points` INT NOT NULL DEFAULT 0,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`pet_id`),
  KEY `idx_pet_rank_power` (`power`),
  KEY `idx_pet_rank_wins` (`wins`),
  KEY `idx_pet_rank_points` (`points`)
);

CREATE TABLE IF NOT EXISTS `pet_event_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `pet_id` BIGINT NOT NULL,
  `action` VARCHAR(32) NOT NULL,
  `payload_json` TEXT DEFAULT NULL,
  `code` VARCHAR(16) DEFAULT NULL COMMENT '失败错误码，成功为空',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_pet_event_pet_time` (`pet_id`, `created_at`)
);

CREATE TABLE IF NOT EXISTS `pet_agent_idempotency` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `pet_id` BIGINT NOT NULL,
  `token_hash` CHAR(64) NOT NULL,
  `tool_name` VARCHAR(32) NOT NULL,
  `idem_key` VARCHAR(128) NOT NULL,
  `request_hash` CHAR(64) NOT NULL,
  `response_json` TEXT NOT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `expires_at` DATETIME NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pet_idem` (`token_hash`, `tool_name`, `idem_key`)
);

CREATE TABLE IF NOT EXISTS `pet_agent_daily_counter` (
  `pet_id` BIGINT NOT NULL,
  `action` VARCHAR(64) NOT NULL COMMENT 'train/challenge/rest/challenge_pvp:{targetPetId}',
  `stat_date` VARCHAR(10) NOT NULL COMMENT 'yyyy-MM-dd',
  `used` INT NOT NULL DEFAULT 0,
  PRIMARY KEY (`pet_id`, `action`, `stat_date`)
);
