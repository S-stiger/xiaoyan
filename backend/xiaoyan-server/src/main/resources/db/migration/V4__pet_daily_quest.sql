-- Flyway V4：宠物日常任务 + 行动冷却
-- MySQL 5.7 兼容；测试侧 H2 通过 spring.sql.init 执行同一份脚本。

ALTER TABLE `pet`
  ADD COLUMN `last_action_at` DATETIME DEFAULT NULL COMMENT '上次历练/挑战时间，用于行动冷却';

CREATE TABLE IF NOT EXISTS `pet_daily_quest` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `pet_id` BIGINT NOT NULL,
  `quest_date` VARCHAR(10) NOT NULL COMMENT '归属日期 yyyy-MM-dd',
  `quest_code` VARCHAR(32) NOT NULL COMMENT '任务模板 code',
  `title` VARCHAR(64) NOT NULL,
  `target` INT NOT NULL DEFAULT 1 COMMENT '目标次数',
  `progress` INT NOT NULL DEFAULT 0 COMMENT '当前进度',
  `reward_exp` INT NOT NULL DEFAULT 0,
  `reward_points` INT NOT NULL DEFAULT 0,
  `status` VARCHAR(16) NOT NULL DEFAULT 'RUNNING' COMMENT 'RUNNING/DONE',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pet_daily_quest` (`pet_id`, `quest_date`, `quest_code`),
  KEY `idx_pet_daily_quest_pet_date` (`pet_id`, `quest_date`)
);
