-- Flyway V5：宠物装备等级。等级越高越稀有；重复掉落升星，等级取更高者。

ALTER TABLE `pet_weapon`
  ADD COLUMN `item_level` INT NOT NULL DEFAULT 1 COMMENT '装备等级 1~5，越高越难获取' AFTER `type`;

ALTER TABLE `pet_skill`
  ADD COLUMN `item_level` INT NOT NULL DEFAULT 1 COMMENT '装备等级 1~5，越高越难获取' AFTER `type`;
