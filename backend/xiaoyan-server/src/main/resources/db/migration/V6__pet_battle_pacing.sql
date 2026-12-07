-- Flyway V6：单场战斗节奏控制
-- 去掉战斗之间的冷却，改为「开始 -> 等待 -> 结算」：结果在开始时锁定，到 ready_at 才允许客户端/AI 读取。
-- MySQL 5.7 兼容；测试侧 H2 通过 spring.sql.init 执行同一份脚本。
-- 注意用多条 ALTER，H2 2.1 不支持一条 ALTER 里逗号追加多个列。

ALTER TABLE `pet_battle_log`
  ADD COLUMN `status` VARCHAR(16) NOT NULL DEFAULT 'FINISHED' COMMENT 'RUNNING/SETTLING/FINISHED';

ALTER TABLE `pet_battle_log`
  ADD COLUMN `started_at` DATETIME DEFAULT NULL COMMENT '战斗开始时间';

ALTER TABLE `pet_battle_log`
  ADD COLUMN `ready_at` DATETIME DEFAULT NULL COMMENT '允许结算/读取结果的时间';

ALTER TABLE `pet_battle_log`
  ADD COLUMN `finished_at` DATETIME DEFAULT NULL COMMENT '实际结算时间';

ALTER TABLE `pet_battle_log`
  ADD COLUMN `pending_json` TEXT DEFAULT NULL COMMENT '开始时就锁定的战斗结果快照，结算前不对外暴露';

ALTER TABLE `pet_battle_log`
  ADD COLUMN `reward_json` TEXT DEFAULT NULL COMMENT '结算后的掉落与超额标记';
