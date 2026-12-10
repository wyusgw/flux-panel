-- Preserve account identities. If duplicate login names exist, resolve them by user ID before retrying.
-- SELECT `user`, GROUP_CONCAT(id ORDER BY id) FROM `user` GROUP BY `user` HAVING COUNT(*) > 1;
SET @sql = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'user' AND index_name = 'uk_user_login'
), 'SELECT 1', 'ALTER TABLE `user` ADD UNIQUE KEY `uk_user_login` (`user`)');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 資料庫結構升級腳本。
-- 請指定目標資料庫後執行，例如：mysql -u <user> -p <database> < database/update.sql
-- 每項變更都會先檢查目前結構，可重複執行。
-- 数据库结构更新

-- user 表：删除 name 字段（如果存在）
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'user'
        AND column_name = 'name'
    ),
    'ALTER TABLE `user` DROP COLUMN `name`;',
    'SELECT "Column `name` not exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- node 表：删除 port 字段、添加 server_ip 字段（如果不存在）
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'node'
        AND column_name = 'port'
    ),
    'ALTER TABLE `node` DROP COLUMN `port`;',
    'SELECT "Column `port` not exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'node'
        AND column_name = 'server_ip'
    ),
    'ALTER TABLE `node` ADD COLUMN `server_ip` VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;',
    'SELECT "Column `server_ip` already exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 将 ip 赋值给 server_ip（如果字段都存在）
UPDATE `node`
SET `server_ip` = `ip`
WHERE `server_ip` IS NULL;

-- node 表：修改 ip 字段类型为 longtext
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'node'
        AND column_name = 'ip'
        AND data_type = 'varchar'
    ),
    'ALTER TABLE `node` MODIFY COLUMN `ip` LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;',
    'SELECT "Column `ip` not exists or already modified in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- node 表：添加 version 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'node'
        AND column_name = 'version'
    ),
    'ALTER TABLE `node` ADD COLUMN `version` VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL;',
    'SELECT "Column `version` already exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- node 表：添加 port_sta 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'node'
        AND column_name = 'port_sta'
    ),
    'ALTER TABLE `node` ADD COLUMN `port_sta` INT(10) DEFAULT 1000 COMMENT "端口起始范围";',
    'SELECT "Column `port_sta` already exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- node 表：添加 port_end 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'node'
        AND column_name = 'port_end'
    ),
    'ALTER TABLE `node` ADD COLUMN `port_end` INT(10) DEFAULT 65535 COMMENT "端口结束范围";',
    'SELECT "Column `port_end` already exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 为现有节点设置默认端口范围
UPDATE `node`
SET `port_sta` = COALESCE(`port_sta`, 1000), `port_end` = COALESCE(`port_end`, 65535)
WHERE `port_sta` IS NULL OR `port_end` IS NULL;

-- node 表：添加 http、tls、socks 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'node'
        AND column_name = 'http'
    ),
    'ALTER TABLE `node` ADD COLUMN `http` INT(10) DEFAULT 0 COMMENT "HTTP 服务端口";',
    'SELECT "Column `http` already exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'node'
        AND column_name = 'tls'
    ),
    'ALTER TABLE `node` ADD COLUMN `tls` INT(10) DEFAULT 0 COMMENT "TLS 服务端口";',
    'SELECT "Column `tls` already exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'node'
        AND column_name = 'socks'
    ),
    'ALTER TABLE `node` ADD COLUMN `socks` INT(10) DEFAULT 0 COMMENT "SOCKS 服务端口";',
    'SELECT "Column `socks` already exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 为现有节点设置 http、tls、socks 默认值
UPDATE `node`
SET `http` = IFNULL(`http`, 0),
    `tls` = IFNULL(`tls`, 0),
    `socks` = IFNULL(`socks`, 0);

-- tunnel 表：删除废弃字段（如果存在）
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'tunnel'
        AND column_name = 'in_port_sta'
    ),
    'ALTER TABLE `tunnel` DROP COLUMN `in_port_sta`;',
    'SELECT "Column `in_port_sta` not exists in `tunnel`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'tunnel'
        AND column_name = 'in_port_end'
    ),
    'ALTER TABLE `tunnel` DROP COLUMN `in_port_end`;',
    'SELECT "Column `in_port_end` not exists in `tunnel`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'tunnel'
        AND column_name = 'out_ip_sta'
    ),
    'ALTER TABLE `tunnel` DROP COLUMN `out_ip_sta`;',
    'SELECT "Column `out_ip_sta` not exists in `tunnel`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'tunnel'
        AND column_name = 'out_ip_end'
    ),
    'ALTER TABLE `tunnel` DROP COLUMN `out_ip_end`;',
    'SELECT "Column `out_ip_end` not exists in `tunnel`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- tunnel 表：添加 tcp_listen_addr、udp_listen_addr、protocol（如果不存在）

-- tcp_listen_addr
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'tunnel'
        AND column_name = 'tcp_listen_addr'
    ),
    'ALTER TABLE `tunnel` ADD COLUMN `tcp_listen_addr` VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT "0.0.0.0";',
    'SELECT "Column `tcp_listen_addr` already exists in `tunnel`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- udp_listen_addr
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'tunnel'
        AND column_name = 'udp_listen_addr'
    ),
    'ALTER TABLE `tunnel` ADD COLUMN `udp_listen_addr` VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT "0.0.0.0";',
    'SELECT "Column `udp_listen_addr` already exists in `tunnel`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- protocol
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'tunnel'
        AND column_name = 'protocol'
    ),
    'ALTER TABLE `tunnel` ADD COLUMN `protocol` VARCHAR(10) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT "tls";',
    'SELECT "Column `protocol` already exists in `tunnel`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- traffic_ratio (流量倍率)
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'tunnel'
        AND column_name = 'traffic_ratio'
    ),
    'ALTER TABLE `tunnel` ADD COLUMN `traffic_ratio` DECIMAL(5,1) DEFAULT 1.0 COMMENT "流量倍率";',
    'SELECT "Column `traffic_ratio` already exists in `tunnel`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 为现有数据设置默认流量倍率
UPDATE `tunnel`
SET `traffic_ratio` = 1.0
WHERE `traffic_ratio` IS NULL;

-- forward 表：删除 proxy_protocol 字段（如果存在）
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'proxy_protocol'
    ),
    'ALTER TABLE `forward` DROP COLUMN `proxy_protocol`;',
    'SELECT "Column `proxy_protocol` not exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- forward 表：修改 remote_addr 字段类型为 longtext
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'remote_addr'
        AND data_type = 'varchar'
    ),
    'ALTER TABLE `forward` MODIFY COLUMN `remote_addr` LONGTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL;',
    'SELECT "Column `remote_addr` not exists or already modified in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- forward 表：添加 strategy 字段（负载均衡策略）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'strategy'
    ),
    'ALTER TABLE `forward` ADD COLUMN `strategy` VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT "fifo" COMMENT "负载均衡策略";',
    'SELECT "Column `strategy` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 为现有数据设置默认负载均衡策略
UPDATE `forward`
SET `strategy` = 'fifo'
WHERE `strategy` IS NULL;

-- forward 表：添加 inx 字段（排序索引）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'inx'
    ),
    'ALTER TABLE `forward` ADD COLUMN `inx` INT(10) DEFAULT 0 COMMENT "排序索引";',
    'SELECT "Column `inx` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 为现有数据设置默认排序索引
UPDATE `forward`
SET `inx` = 0
WHERE `inx` IS NULL;

-- tunnel 表：添加 interface_name 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'tunnel'
        AND column_name = 'interface_name'
    ),
    'ALTER TABLE `tunnel` ADD COLUMN `interface_name` VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL;',
    'SELECT "Column `interface_name` already exists in `tunnel`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- tunnel 表：添加 is_auto 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'tunnel'
        AND column_name = 'is_auto'
    ),
    'ALTER TABLE `tunnel` ADD COLUMN `is_auto` INT(10) NOT NULL DEFAULT 0;',
    'SELECT "Column `is_auto` already exists in `tunnel`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- forward 表：添加 interface_name 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'interface_name'
    ),
    'ALTER TABLE `forward` ADD COLUMN `interface_name` VARCHAR(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL;',
    'SELECT "Column `interface_name` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- vite_config 表改名为 config，可重复执行：
-- 只有旧表时直接改名；两张表都在（全新安装后导入了旧备份）时以旧表的值为准合并进 config，再删除旧表
SET @old_config_exists = (SELECT COUNT(*) FROM information_schema.TABLES WHERE table_schema = DATABASE() AND table_name = 'vite_config');
SET @new_config_exists = (SELECT COUNT(*) FROM information_schema.TABLES WHERE table_schema = DATABASE() AND table_name = 'config');

SET @sql = IF(@old_config_exists = 1 AND @new_config_exists = 0,
  'RENAME TABLE `vite_config` TO `config`',
  'SELECT "Table `vite_config` rename skipped"');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 创建 config 表（如果不存在）
CREATE TABLE IF NOT EXISTS `config` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `name` varchar(200) NOT NULL,
  `value` longtext NOT NULL,
  `time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `unique_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 支付渠道等配置保存完整 JSON，在合并旧表之前先扩容。
SET @sql = (
  SELECT IF(EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE table_schema = DATABASE()
      AND table_name = 'config'
      AND column_name = 'value'
      AND data_type <> 'longtext'
  ), 'ALTER TABLE `config` MODIFY COLUMN `value` LONGTEXT NOT NULL', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(@old_config_exists = 1 AND @new_config_exists = 1,
  'INSERT INTO `config` (`name`, `value`, `time`) SELECT `name`, `value`, `time` FROM `vite_config` ON DUPLICATE KEY UPDATE `value` = VALUES(`value`), `time` = VALUES(`time`)',
  'SELECT "Table `vite_config` merge skipped"');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(@old_config_exists = 1 AND @new_config_exists = 1,
  'DROP TABLE `vite_config`',
  'SELECT "Table `vite_config` drop skipped"');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 创建 statistics_flow 表（如果不存在）
CREATE TABLE IF NOT EXISTS `statistics_flow` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `user_id` int(10) NOT NULL,
  `flow` bigint(20) NOT NULL,
  `total_flow` bigint(20) NOT NULL,
  `time` varchar(100) NOT NULL,
  `created_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- statistics_flow 表：添加 created_time 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'statistics_flow'
        AND column_name = 'created_time'
    ),
    'ALTER TABLE `statistics_flow` ADD COLUMN `created_time` BIGINT(20) NOT NULL DEFAULT 0 COMMENT "创建时间毫秒时间戳";',
    'SELECT "Column `created_time` already exists in `statistics_flow`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 为现有记录设置当前毫秒时间戳（仅当 created_time 为 0 或 NULL 时）
UPDATE `statistics_flow`
SET `created_time` = UNIX_TIMESTAMP() * 1000
WHERE `created_time` = 0 OR `created_time` IS NULL;

-- 创建 user_group 表（如果不存在）
CREATE TABLE IF NOT EXISTS `user_group` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `name` varchar(200) DEFAULT NULL,
  `sort` int(10) NOT NULL DEFAULT 0,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 创建 package_plan 表（如果不存在）
CREATE TABLE IF NOT EXISTS `package_plan` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `name` varchar(200) NOT NULL,
  `type` varchar(50) NOT NULL DEFAULT 'traffic',
  `group_id` bigint(20) NOT NULL,
  `traffic` bigint(20) NOT NULL DEFAULT 0,
  `max_rules` int(10) NOT NULL DEFAULT 0,
  `price` decimal(10,2) NOT NULL DEFAULT 0.00,
  `hidden` int(10) NOT NULL DEFAULT 0,
  `sort` int(10) NOT NULL DEFAULT 0,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- user 表：添加 group_id 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'user'
        AND column_name = 'group_id'
    ),
    'ALTER TABLE `user` ADD COLUMN `group_id` BIGINT(20) DEFAULT NULL;',
    'SELECT "Column `group_id` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- user 表：添加 package_id 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'user'
        AND column_name = 'package_id'
    ),
    'ALTER TABLE `user` ADD COLUMN `package_id` BIGINT(20) DEFAULT NULL;',
    'SELECT "Column `package_id` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- user 表：添加 wallet_balance 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'user'
        AND column_name = 'wallet_balance'
    ),
    'ALTER TABLE `user` ADD COLUMN `wallet_balance` DECIMAL(20,2) NOT NULL DEFAULT 0.00 COMMENT "钱包余额";',
    'SELECT "Column `wallet_balance` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 已经付款的旧订单（含面板取消后仍到账的付款）需要足够的余额空间。
SET @sql = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'wallet_balance'
    AND numeric_precision < 20 AND numeric_scale = 2
), 'ALTER TABLE `user` MODIFY COLUMN `wallet_balance` DECIMAL(20,2) NOT NULL DEFAULT 0.00 COMMENT "钱包余额"', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- user 表：添加 auto_renew 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'user'
        AND column_name = 'auto_renew'
    ),
    'ALTER TABLE `user` ADD COLUMN `auto_renew` INT(10) NOT NULL DEFAULT 0 COMMENT "自动续费";',
    'SELECT "Column `auto_renew` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 创建 forward_group 表（如果不存在）
CREATE TABLE IF NOT EXISTS `forward_group` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `user_id` int(10) DEFAULT NULL,
  `name` varchar(200) NOT NULL,
  `sort` int(10) NOT NULL DEFAULT 0,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- forward 表：添加 group_id 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'group_id'
    ),
    'ALTER TABLE `forward` ADD COLUMN `group_id` BIGINT(20) DEFAULT NULL;',
    'SELECT "Column `group_id` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- forward 表：添加 accept_proxy_protocol 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'accept_proxy_protocol'
    ),
    'ALTER TABLE `forward` ADD COLUMN `accept_proxy_protocol` INT(10) NOT NULL DEFAULT 0 COMMENT "接受Proxy Protocol";',
    'SELECT "Column `accept_proxy_protocol` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- forward 表：添加 send_proxy_protocol 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'send_proxy_protocol'
    ),
    'ALTER TABLE `forward` ADD COLUMN `send_proxy_protocol` INT(10) NOT NULL DEFAULT 0 COMMENT "发送Proxy Protocol";',
    'SELECT "Column `send_proxy_protocol` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- forward 表：添加 ip_limit 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'ip_limit'
    ),
    'ALTER TABLE `forward` ADD COLUMN `ip_limit` INT(10) NOT NULL DEFAULT 0 COMMENT "单IP连接数限制";',
    'SELECT "Column `ip_limit` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- forward 表：添加 conn_limit 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'conn_limit'
    ),
    'ALTER TABLE `forward` ADD COLUMN `conn_limit` INT(10) NOT NULL DEFAULT 0 COMMENT "总连接数限制";',
    'SELECT "Column `conn_limit` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- package_plan 表：添加 duration_days 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'package_plan'
        AND column_name = 'duration_days'
    ),
    'ALTER TABLE `package_plan` ADD COLUMN `duration_days` INT(10) NOT NULL DEFAULT 0 COMMENT "有效天数，0为永久";',
    'SELECT "Column `duration_days` already exists in `package_plan`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 创建 device_group 表（如果不存在）
CREATE TABLE IF NOT EXISTS `device_group` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `name` varchar(200) NOT NULL,
  `node_id` bigint(20) NOT NULL,
  `user_group_id` bigint(20) DEFAULT NULL,
  `ratio` decimal(10,2) NOT NULL DEFAULT 1.00,
  `hide_in_probe` int(10) NOT NULL DEFAULT 0,
  `remark` varchar(500) DEFAULT NULL,
  `sort` int(10) NOT NULL DEFAULT 0,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- forward 表：添加 in_device_group_id 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'in_device_group_id'
    ),
    'ALTER TABLE `forward` ADD COLUMN `in_device_group_id` BIGINT(20) DEFAULT NULL;',
    'SELECT "Column `in_device_group_id` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- forward 表：添加 out_device_group_id 字段（如果不存在）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'out_device_group_id'
    ),
    'ALTER TABLE `forward` ADD COLUMN `out_device_group_id` BIGINT(20) DEFAULT NULL;',
    'SELECT "Column `out_device_group_id` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- forward 表：设备组模式不创建 tunnel 记录，tunnel_id 必须允许为空
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'tunnel_id'
        AND is_nullable = 'NO'
    ),
    'ALTER TABLE `forward` MODIFY COLUMN `tunnel_id` INT(10) DEFAULT NULL;',
    'SELECT "Column `tunnel_id` already allows NULL";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 创建 orders 表（如果不存在）
CREATE TABLE IF NOT EXISTS `orders` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `order_no` varchar(64) NOT NULL,
  `user_id` int(10) NOT NULL,
  `user_name` varchar(100) DEFAULT NULL,
  `type` varchar(50) NOT NULL DEFAULT 'package',
  `package_id` bigint(20) DEFAULT NULL,
  `redeem_code` varchar(100) DEFAULT NULL,
  `channel_id` varchar(64) DEFAULT NULL,
  `trade_no` varchar(64) DEFAULT NULL,
  `info` varchar(500) DEFAULT NULL,
  `amount` decimal(10,2) NOT NULL DEFAULT 0.00,
  `order_status` int(10) NOT NULL DEFAULT 1,
  `paid_time` bigint(20) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY `unique_order_no` (`order_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- orders 表：添加 redeem_code 字段（如果不存在，兼容已创建过 orders 表但缺少该字段的情况）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'orders'
        AND column_name = 'redeem_code'
    ),
    'ALTER TABLE `orders` ADD COLUMN `redeem_code` VARCHAR(100) DEFAULT NULL;',
    'SELECT "Column `redeem_code` already exists in `orders`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 补齐旧版订单表中的支付渠道和网关交易号。
SET @sql = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'channel_id'
), 'SELECT 1', 'ALTER TABLE `orders` ADD COLUMN `channel_id` varchar(64) DEFAULT NULL');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'trade_no'
), 'SELECT 1', 'ALTER TABLE `orders` ADD COLUMN `trade_no` varchar(64) DEFAULT NULL');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 创建 redeem_code 表（如果不存在）
CREATE TABLE IF NOT EXISTS `redeem_code` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `code` varchar(100) NOT NULL,
  `type` varchar(20) NOT NULL DEFAULT 'discount',
  `package_id` bigint(20) DEFAULT NULL,
  `discount_ratio` int(10) NOT NULL DEFAULT 100,
  `amount` decimal(10,2) DEFAULT NULL,
  `uses_remaining` int(10) NOT NULL DEFAULT 1,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY `unique_redeem_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 兑换码新增「兑换套餐（免费）」「兑换余额」两种类型：type 字段区分兑换类型（discount-折扣购买套餐，package-直接免费兑换套餐，balance-直接兑换钱包余额），
-- amount 字段供 balance 类型使用；package_id 改为允许为空（balance 类型不关联套餐）
ALTER TABLE `redeem_code` MODIFY `package_id` bigint(20) DEFAULT NULL;
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'redeem_code' AND column_name = 'type'
    ),
    'ALTER TABLE `redeem_code` ADD COLUMN `type` VARCHAR(20) NOT NULL DEFAULT ''discount'' AFTER `code`, ADD COLUMN `amount` DECIMAL(10,2) DEFAULT NULL AFTER `discount_ratio`;',
    'SELECT "Columns `type`/`amount` already exist in `redeem_code`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 创建 device_group_chain_hop 表（如果不存在）：链式出口设备组（direction='chain'）的多跳配置
CREATE TABLE IF NOT EXISTS `device_group_chain_hop` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `device_group_id` bigint(20) NOT NULL,
  `hop_order` int(10) NOT NULL,
  `target_device_group_id` bigint(20) NOT NULL,
  `mux` tinyint(1) NOT NULL DEFAULT '0',
  `created_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_device_group_id` (`device_group_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- device_group.node_id 允许为空：链式出口设备组（direction='chain'）没有自己的物理节点
ALTER TABLE `device_group` MODIFY `node_id` bigint(20) DEFAULT NULL;

-- 设备离线通知：device_group 按设备组覆盖的离线宽限期/保留期（为空则继承全局默认设置）
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'device_group' AND column_name = 'offline_grace_enabled'
    ),
    'ALTER TABLE `device_group` ADD COLUMN `offline_grace_enabled` TINYINT(1) DEFAULT NULL, ADD COLUMN `offline_grace_seconds` INT(10) DEFAULT NULL, ADD COLUMN `offline_retain_enabled` TINYINT(1) DEFAULT NULL, ADD COLUMN `offline_retain_seconds` INT(10) DEFAULT NULL;',
    'SELECT "Columns `offline_*` already exist in `device_group`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 创建 user_daily_raw_flow 表（如果不存在）：用户按自然日累计的原始流量（不计流量倍率），
-- 供"我的转发规则"页「统计数据」弹窗的今日/昨日流量展示使用
CREATE TABLE IF NOT EXISTS `user_daily_raw_flow` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `user_id` int(10) NOT NULL,
  `day` varchar(10) NOT NULL,
  `raw_bytes` bigint(20) NOT NULL DEFAULT '0',
  `updated_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uniq_user_day` (`user_id`,`day`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 简化"分配隧道权限"：不再让管理员为每个用户隧道权限单独设置 流量限制/转发数量/流量重置日期/到期时间/限速规则，
-- 这些改由账号本身的套餐额度统一控制（避免账号层与隧道层两套限制重复配置、互相打架）。
-- 放开这几列的 NOT NULL 约束，新建/编辑的记录不再写入这些字段（保留旧数据，不做破坏性删除）。
ALTER TABLE `user_tunnel`
  MODIFY `num` int(10) DEFAULT NULL,
  MODIFY `flow` bigint(20) DEFAULT NULL,
  MODIFY `flow_reset_time` bigint(20) DEFAULT NULL,
  MODIFY `exp_time` bigint(20) DEFAULT NULL;

-- 创建 invite_code 表（如果不存在）：邀请码/注册码，配合站点设置里的 invite_register_policy 使用
CREATE TABLE IF NOT EXISTS `invite_code` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `code` varchar(100) NOT NULL,
  `uses_remaining` int(10) NOT NULL DEFAULT 1,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY `unique_invite_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- user.exp_time 允许为空：支持新增/编辑用户时把过期时间留空表示"永不过期"
ALTER TABLE `user` MODIFY `exp_time` bigint(20) DEFAULT NULL;

-- 创建通用任务重试队列 task_queue / task_queue_node（如果不存在）：
-- 任务类型化的异步重试队列，取代原先只服务转发同步的 forward_sync_queue，
-- 目前接入了 FORWARD_SYNC（转发同步）与 TELEGRAM_NOTIFY（Telegram 通知发送）两种任务类型
CREATE TABLE IF NOT EXISTS `task_queue` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `task_type` varchar(50) NOT NULL,
  `dedup_key` varchar(100) DEFAULT NULL,
  `payload` text,
  `status` varchar(20) NOT NULL DEFAULT 'PENDING',
  `retry_count` int(10) NOT NULL DEFAULT 0,
  `last_error` varchar(500) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) NOT NULL,
  `completed_time` bigint(20) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `unique_task_queue_type_dedup` (`task_type`,`dedup_key`),
  KEY `idx_task_queue_status` (`status`,`completed_time`),
  KEY `idx_task_queue_status_retry_count` (`status`,`retry_count`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `task_queue_node` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `task_queue_id` bigint(20) NOT NULL,
  `node_id` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_task_queue_node_task` (`task_queue_id`),
  KEY `idx_task_queue_node_node` (`node_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- task_queue 表在本次更新之前已存在时（上一版 update.sql 已跑过），为其补上 status/completed_time 字段
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'task_queue'
        AND column_name = 'status'
    ),
    'SELECT "Column `status` already exists in `task_queue`";',
    'ALTER TABLE `task_queue` ADD COLUMN `status` varchar(20) NOT NULL DEFAULT ''PENDING'' AFTER `payload`, ADD COLUMN `completed_time` bigint(20) DEFAULT NULL AFTER `updated_time`, ADD KEY `idx_task_queue_status` (`status`,`completed_time`);'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 为已有的任务队列补上按状态和重试次数查询的索引
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.STATISTICS
      WHERE table_schema = DATABASE()
        AND table_name = 'task_queue'
        AND index_name = 'idx_task_queue_status_retry_count'
    ),
    'SELECT "Index `idx_task_queue_status_retry_count` already exists in `task_queue`";',
    'ALTER TABLE `task_queue` ADD KEY `idx_task_queue_status_retry_count` (`status`,`retry_count`);'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 用可索引的生成列计算退避时间，已有任务直接沿用原来的重试次数和更新时间。
-- 转发路径恢复任务在切换前登记，留出一分钟作为补救等待；切换失败时仍由调用方立即派发。
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'task_queue' AND column_name = 'next_run_at'
    ),
    'SELECT "Column `next_run_at` already exists in `task_queue`";',
    'ALTER TABLE `task_queue` ADD COLUMN `next_run_at` bigint(20) GENERATED ALWAYS AS (
      `updated_time` + CASE
        WHEN `retry_count` <= 0 THEN
          CASE WHEN `task_type` = ''FORWARD_SYNC'' AND `dedup_key` LIKE ''deployment:%'' THEN 60000 ELSE 0 END
        WHEN `retry_count` = 1 THEN 300000
        WHEN `retry_count` = 2 THEN 600000
        WHEN `retry_count` = 3 THEN 1200000
        WHEN `retry_count` = 4 THEN 2400000
        ELSE 3600000
      END
    ) STORED;'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1 FROM information_schema.STATISTICS
      WHERE table_schema = DATABASE() AND table_name = 'task_queue' AND index_name = 'idx_task_queue_status_next_run'
    ),
    'SELECT "Index `idx_task_queue_status_next_run` already exists in `task_queue`";',
    'ALTER TABLE `task_queue` ADD KEY `idx_task_queue_status_next_run` (`status`,`next_run_at`);'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- forward_sync_queue 已被 task_queue 取代（本次更新一并引入，未见于早期版本），此前若已执行过
-- 上一版 update.sql 创建过该表，这里清理掉，避免和新的通用队列表混淆
DROP TABLE IF EXISTS `forward_sync_queue`;

-- device_group 表：添加 protocol 字段（如果不存在），出口/入口＋出口设备组用来配置出口协议类型
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'device_group'
        AND column_name = 'protocol'
    ),
    'SELECT "Column `protocol` already exists in `device_group`";',
    'ALTER TABLE `device_group` ADD COLUMN `protocol` varchar(20) NOT NULL DEFAULT ''tls'' AFTER `direction`;'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- device_group 表：添加 owner_user_id / shared 字段（如果不存在），用于"单端隧道"用户自建设备组
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'device_group'
        AND column_name = 'owner_user_id'
    ),
    'SELECT "Column `owner_user_id` already exists in `device_group`";',
    'ALTER TABLE `device_group` ADD COLUMN `owner_user_id` bigint(20) DEFAULT NULL AFTER `user_group_id`, ADD COLUMN `shared` tinyint(1) NOT NULL DEFAULT 0 AFTER `owner_user_id`;'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 创建 single_tunnel_group 表（如果不存在）：单端组，普通用户自己建立用来给自己的单端隧道设备分组分类
CREATE TABLE IF NOT EXISTS `single_tunnel_group` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `name` varchar(200) DEFAULT NULL,
  `owner_user_id` bigint(20) DEFAULT NULL,
  `sort` int(10) NOT NULL DEFAULT 0,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  KEY `idx_single_tunnel_group_owner` (`owner_user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 旧版的全局分组没有所有者。先补字段，再按数据状态清理，以便中断后重试。
SET @single_tunnel_group_owner_existed = (
  SELECT COUNT(*)
  FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE()
    AND table_name = 'single_tunnel_group'
    AND column_name = 'owner_user_id'
);

SET @sql = IF(@single_tunnel_group_owner_existed > 0,
  'SELECT "Column `owner_user_id` already exists in `single_tunnel_group`";',
  'ALTER TABLE `single_tunnel_group` ADD COLUMN `owner_user_id` bigint(20) DEFAULT NULL AFTER `name`, ADD KEY `idx_single_tunnel_group_owner` (`owner_user_id`);'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- device_group 表：添加 single_tunnel_group_id 字段（如果不存在），用户自建单端隧道设备时选择所属单端组
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'device_group'
        AND column_name = 'single_tunnel_group_id'
    ),
    'SELECT "Column `single_tunnel_group_id` already exists in `device_group`";',
    'ALTER TABLE `device_group` ADD COLUMN `single_tunnel_group_id` int(10) DEFAULT NULL AFTER `owner_user_id`;'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 先解除旧组和已删除组的引用；有所有者的分组及其引用保留。
UPDATE `device_group` SET `single_tunnel_group_id` = NULL
WHERE `single_tunnel_group_id` IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM `single_tunnel_group` g
  WHERE g.id = `device_group`.`single_tunnel_group_id` AND g.owner_user_id IS NOT NULL
);
DELETE FROM `single_tunnel_group` WHERE owner_user_id IS NULL;

-- 创建 device_group_user_group_relation 表（如果不存在）：设备组与用户组的多对多关联，
-- 一个设备组可以同时对多个用户组可见，取代原本 device_group.user_group_id 单一字段
CREATE TABLE IF NOT EXISTS `device_group_user_group_relation` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `device_group_id` bigint(20) NOT NULL,
  `user_group_id` bigint(20) NOT NULL,
  `created_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_device_group_user_group_relation_group` (`device_group_id`),
  KEY `idx_device_group_user_group_relation_user_group` (`user_group_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- device_group 表：把既有的 user_group_id 单值迁移进 device_group_user_group_relation，再删除该列。
-- 用 @device_group_user_group_id_exists 记录列是否原本就存在，确保数据搬迁只在这次真正做了迁移时
-- 执行一次，往后重复执行 update.sql 不会因为列已删除而报错，也不会重复插入关联记录
SET @device_group_user_group_id_exists = (
  SELECT COUNT(*)
  FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE()
    AND table_name = 'device_group'
    AND column_name = 'user_group_id'
);

SET @sql = IF(@device_group_user_group_id_exists > 0,
  'INSERT INTO `device_group_user_group_relation` (`device_group_id`, `user_group_id`, `created_time`)
   SELECT `id`, `user_group_id`, UNIX_TIMESTAMP() * 1000
   FROM `device_group`
   WHERE `user_group_id` IS NOT NULL
     AND NOT EXISTS (
       SELECT 1 FROM `device_group_user_group_relation` r
       WHERE r.device_group_id = `device_group`.`id` AND r.user_group_id = `device_group`.`user_group_id`
     );',
  'SELECT "device_group.user_group_id already migrated or does not exist, skip data copy";'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(@device_group_user_group_id_exists > 0,
  'ALTER TABLE `device_group` DROP COLUMN `user_group_id`;',
  'SELECT "Column `user_group_id` already removed from `device_group`";'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- user 表：补齐自动续费成功/失败、到期提醒、流量提醒这三类通知的用户级开关（此前只有收款/设备状态两类有开关，
-- 其余三类不受用户控制、只要绑定了 Telegram 就必发）。默认开启（1），保持迁移前"绑定即必发"的既有行为不变
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'notify_renew_mode'
    ),
    'ALTER TABLE `user` ADD COLUMN `notify_renew_mode` tinyint(4) NOT NULL DEFAULT 1 COMMENT "自动续费成功/失败推送（0-不接收，1-接收）";',
    'SELECT "Column `notify_renew_mode` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'notify_expiry_mode'
    ),
    'ALTER TABLE `user` ADD COLUMN `notify_expiry_mode` tinyint(4) NOT NULL DEFAULT 1 COMMENT "套餐到期提醒推送（0-不接收，1-接收）";',
    'SELECT "Column `notify_expiry_mode` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'notify_flow_mode'
    ),
    'ALTER TABLE `user` ADD COLUMN `notify_flow_mode` tinyint(4) NOT NULL DEFAULT 1 COMMENT "流量即将用尽提醒推送（0-不接收，1-接收）";',
    'SELECT "Column `notify_flow_mode` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- user 表：把原本共用的 telegram_last_reminder_date 去重字段拆分为到期/流量各自独立的字段，
-- 避免同一天内两类提醒共用一个去重标记、互相影响（例如当天已发过到期提醒就不再检查流量提醒）。
-- 用 @telegram_last_reminder_date_exists 记录旧列是否原本存在，确保数据搬迁只在真正做了迁移时执行一次
SET @telegram_last_reminder_date_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'telegram_last_reminder_date'
);

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'telegram_last_expiry_reminder_date'
    ),
    'ALTER TABLE `user` ADD COLUMN `telegram_last_expiry_reminder_date` varchar(10) DEFAULT NULL;',
    'SELECT "Column `telegram_last_expiry_reminder_date` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'telegram_last_flow_reminder_date'
    ),
    'ALTER TABLE `user` ADD COLUMN `telegram_last_flow_reminder_date` varchar(10) DEFAULT NULL;',
    'SELECT "Column `telegram_last_flow_reminder_date` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(@telegram_last_reminder_date_exists > 0,
  'UPDATE `user` SET `telegram_last_expiry_reminder_date` = `telegram_last_reminder_date` WHERE `telegram_last_reminder_date` IS NOT NULL AND `telegram_last_expiry_reminder_date` IS NULL;',
  'SELECT "Column `telegram_last_reminder_date` does not exist, skip expiry dedup migration";'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(@telegram_last_reminder_date_exists > 0,
  'UPDATE `user` SET `telegram_last_flow_reminder_date` = `telegram_last_reminder_date` WHERE `telegram_last_reminder_date` IS NOT NULL AND `telegram_last_flow_reminder_date` IS NULL;',
  'SELECT "Column `telegram_last_reminder_date` does not exist, skip flow dedup migration";'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(@telegram_last_reminder_date_exists > 0,
  'ALTER TABLE `user` DROP COLUMN `telegram_last_reminder_date`;',
  'SELECT "Column `telegram_last_reminder_date` already removed from `user`";'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 创建 telegram_send_log 表（如果不存在）：Telegram 通知发送记录，每次尝试发送（无论成功/失败）都登记一条，
-- 供管理员查看送达状态；与 task_queue 的 TELEGRAM_NOTIFY 类型不同，后者只登记失败后待重试的任务，
-- 这里覆盖全部发送历史
CREATE TABLE IF NOT EXISTS `telegram_send_log` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `user_id` bigint(20) DEFAULT NULL,
  `chat_id` varchar(64) NOT NULL,
  `type` varchar(50) NOT NULL,
  `content` text,
  `status` varchar(20) NOT NULL,
  `error` varchar(500) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_telegram_send_log_created` (`created_time`),
  KEY `idx_telegram_send_log_type_status` (`type`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 创建 node_daily_raw_flow 表（如果不存在）：节点按自然日累计的原始流量（不计流量倍率），
-- 供管理员仪表盘「今日/昨日节点流量排行」使用；此前这两张排行表一直是前端写死的空数组占位，
-- 从未真正统计过节点维度的流量，这里补上数据来源（与 user_daily_raw_flow 同一次流量上报各自累计）
CREATE TABLE IF NOT EXISTS `node_daily_raw_flow` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `node_id` bigint(20) NOT NULL,
  `day` varchar(10) NOT NULL,
  `raw_bytes` bigint(20) NOT NULL DEFAULT '0',
  `updated_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uniq_node_day` (`node_id`,`day`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 创建 task_error_log 表（如果不存在）：任务队列报错日志，任务首次登记进队列以及每次重试失败时各记一条，
-- 供队列监控页统计报错数量，默认超过 7 天由定时任务清理，可在站点设置中修改
CREATE TABLE IF NOT EXISTS `task_error_log` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `task_type` varchar(50) NOT NULL,
  `error` varchar(500) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_task_error_log_created` (`created_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 创建 node_traffic_cycle 表（如果不存在）：节点状态页的周期流量（默认每月 1 日重置，重置日可在站点设置
-- node_traffic_reset_day 调整），由节点上报的网卡累计流量按差值累加得到，服务器重启导致网卡计数器归零时也不会丢失已累计的部分
CREATE TABLE IF NOT EXISTS `node_traffic_cycle` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `node_id` bigint(20) NOT NULL,
  `cycle_start` bigint(20) NOT NULL,
  `up_bytes` bigint(20) NOT NULL DEFAULT '0',
  `down_bytes` bigint(20) NOT NULL DEFAULT '0',
  `last_raw_up` bigint(20) NOT NULL DEFAULT '0',
  `last_raw_down` bigint(20) NOT NULL DEFAULT '0',
  `updated_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uniq_node` (`node_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- user 表新增 flow_reset_clock：用户流量重置时刻（HH:mm，默认 00:00），与 flow_reset_time（每月第几日）配合，
-- 用户管理里可自定义每月重置日的几点几分重置
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'flow_reset_clock'
    ),
    'ALTER TABLE `user` ADD COLUMN `flow_reset_clock` varchar(5) NOT NULL DEFAULT "00:00" COMMENT "流量重置时刻（HH:mm）";',
    'SELECT "Column `flow_reset_clock` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- package_plan 表新增流量重置：flow_reset_time（-1 沿用用户当前设置，0 不重置，1-31 每月第几日）与 flow_reset_clock（HH:mm），
-- 用户购买/续费套餐时，非 -1 的重置设置会写入用户；已有套餐默认 -1，不改变原有行为
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'package_plan' AND column_name = 'flow_reset_time'
    ),
    'ALTER TABLE `package_plan` ADD COLUMN `flow_reset_time` bigint(20) NOT NULL DEFAULT -1 COMMENT "流量重置日：-1沿用用户设置，0不重置，1-31每月第几日";',
    'SELECT "Column `flow_reset_time` already exists in `package_plan`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'package_plan' AND column_name = 'flow_reset_clock'
    ),
    'ALTER TABLE `package_plan` ADD COLUMN `flow_reset_clock` varchar(5) NOT NULL DEFAULT "00:00" COMMENT "流量重置时刻（HH:mm）";',
    'SELECT "Column `flow_reset_clock` already exists in `package_plan`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 创建 node_online_history 表（如果不存在）：节点在线数量的定时采样记录（每 5 分钟一条，默认保留 31 天），
-- 供管理员仪表盘「节点在线」曲线图使用
CREATE TABLE IF NOT EXISTS `node_online_history` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `sample_time` bigint(20) NOT NULL,
  `online_count` int(10) NOT NULL DEFAULT '0',
  `total_count` int(10) NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `idx_sample_time` (`sample_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- forward 表新增 weights：各目标地址的权重（与 remote_addr 按顺序对应，逗号分隔的正整数），
-- 随机、轮询负载均衡策略按权重分配流量；为空表示不加权，已有规则不受影响
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'forward' AND column_name = 'weights'
    ),
    'ALTER TABLE `forward` ADD COLUMN `weights` VARCHAR(500) DEFAULT NULL COMMENT "各目标地址的权重（逗号分隔）";',
    'SELECT "Column `weights` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- user 表新增 demo_mode：演示模式（0 关闭，1 开启），开启后是演示管理员：能看完整后台，但不能修改，敏感数据打码；已有用户默认关闭
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'demo_mode'
    ),
    'ALTER TABLE `user` ADD COLUMN `demo_mode` tinyint(4) NOT NULL DEFAULT 0 COMMENT "演示模式：0关闭，1开启";',
    'SELECT "Column `demo_mode` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 演示账号的权限分配：可编辑区域与恢复时间；demo_change_log 记录演示账号的改动，到时间只撤销这些改动

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'demo_areas'
    ),
    'ALTER TABLE `user` ADD COLUMN `demo_areas` varchar(255) DEFAULT NULL COMMENT "演示账号可编辑区域（逗号分隔）";',
    'SELECT "Column `demo_areas` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'demo_restore_time'
    ),
    'ALTER TABLE `user` ADD COLUMN `demo_restore_time` varchar(5) DEFAULT NULL COMMENT "每天恢复的时刻（HH:mm），NULL不自动恢复";',
    'SELECT "Column `demo_restore_time` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- demo_areas 曾是 varchar(100)，放不下全部区域；重复执行不会有影响
ALTER TABLE `user` MODIFY COLUMN `demo_areas` varchar(255) DEFAULT NULL COMMENT "演示账号可编辑区域（逗号分隔）";

-- 恢复时间曾按时长存储，含义不同无法换算，直接删除旧列
SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'demo_restore_minutes'
    ),
    'ALTER TABLE `user` DROP COLUMN `demo_restore_minutes`;',
    'SELECT "Column `demo_restore_minutes` does not exist in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'demo_restore_seconds'
    ),
    'ALTER TABLE `user` DROP COLUMN `demo_restore_seconds`;',
    'SELECT "Column `demo_restore_seconds` does not exist in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS `demo_change_log` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `user_id` bigint(20) NOT NULL,
  `table_name` varchar(64) NOT NULL,
  `row_id` varchar(64) NOT NULL,
  `before_json` longtext,
  `after_json` longtext,
  `created_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_row` (`user_id`,`table_name`,`row_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- node 表新增 ss：是否屏蔽 Shadowsocks 等全加密协议（0 否，1 是），按统计特征判断，可能误伤，默认关闭
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'node' AND column_name = 'ss'
    ),
    'ALTER TABLE `node` ADD COLUMN `ss` int(10) NOT NULL DEFAULT 0 COMMENT "是否屏蔽 Shadowsocks 等全加密协议";',
    'SELECT "Column `ss` already exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- user 表新增 menu_permissions：账号能使用的页面（逗号分隔），NULL 表示该角色的全部页面；已有账号不受影响
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'menu_permissions'
    ),
    'ALTER TABLE `user` ADD COLUMN `menu_permissions` varchar(500) DEFAULT NULL COMMENT "账号能使用的页面，NULL表示全部";',
    'SELECT "Column `menu_permissions` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- user 表新增 remark：管理员给用户写的备注
SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'remark'
    ),
    'ALTER TABLE `user` ADD COLUMN `remark` varchar(500) DEFAULT NULL COMMENT "备注";',
    'SELECT "Column `remark` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 连接地址不再限制个数：隧道的入口地址会复制节点的连接地址，放宽为 longtext（重复执行无影响）
SET @sql = (
    SELECT IF(
        EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'tunnel'
              AND column_name = 'in_ip'
              AND data_type <> 'longtext'
        ),
        'ALTER TABLE `tunnel` MODIFY COLUMN `in_ip` LONGTEXT NOT NULL;',
        'SELECT "Column `in_ip` not exists or already modified in `tunnel`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- device_group 表：添加 config 字段（高级编辑保存的 JSON 配置，重复执行无影响）
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'device_group'
              AND column_name = 'config'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `config` LONGTEXT COMMENT "高级编辑保存的 JSON 配置";',
        'SELECT "Column `config` already exists in `device_group`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- user 表：添加 disable_reason 字段（停用原因：0-未停用，1-管理员禁用，2-账号到期；重复执行无影响）
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'user'
              AND column_name = 'disable_reason'
        ),
        'ALTER TABLE `user` ADD COLUMN `disable_reason` INT(10) NOT NULL DEFAULT 0 COMMENT "停用原因：0-未停用，1-管理员禁用，2-账号到期";',
        'SELECT "Column `disable_reason` already exists in `user`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 归类已停用的存量用户（只处理还没有原因的记录，重复执行无影响）：
-- 普通用户到期时间已过的按到期处理，其余按管理员禁用处理，避免把管理员禁用的账号误解封
UPDATE `user` SET `disable_reason` = 2
WHERE `status` = 0 AND `disable_reason` = 0 AND `role_id` <> 0 AND `exp_time` IS NOT NULL AND `exp_time` < UNIX_TIMESTAMP() * 1000;
UPDATE `user` SET `disable_reason` = 1
WHERE `status` = 0 AND `disable_reason` = 0;

-- 补上历史版本漏掉的字段迁移：这些字段只写进了 install.sql，老库升级上来可能没有（重复执行无影响）
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'user'
              AND column_name = 'telegram_chat_id'
        ),
        'ALTER TABLE `user` ADD COLUMN `telegram_chat_id` varchar(64) DEFAULT NULL;',
        'SELECT "Column `telegram_chat_id` already exists in `user`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'user'
              AND column_name = 'telegram_bind_code'
        ),
        'ALTER TABLE `user` ADD COLUMN `telegram_bind_code` varchar(16) DEFAULT NULL;',
        'SELECT "Column `telegram_bind_code` already exists in `user`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'user'
              AND column_name = 'telegram_bind_time'
        ),
        'ALTER TABLE `user` ADD COLUMN `telegram_bind_time` bigint(20) DEFAULT NULL;',
        'SELECT "Column `telegram_bind_time` already exists in `user`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'user'
              AND column_name = 'notify_payment_mode'
        ),
        'ALTER TABLE `user` ADD COLUMN `notify_payment_mode` tinyint(4) NOT NULL DEFAULT 0;',
        'SELECT "Column `notify_payment_mode` already exists in `user`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'user'
              AND column_name = 'notify_device_mode'
        ),
        'ALTER TABLE `user` ADD COLUMN `notify_device_mode` tinyint(4) NOT NULL DEFAULT 0;',
        'SELECT "Column `notify_device_mode` already exists in `user`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'user'
              AND column_name = 'notify_device_groups'
        ),
        'ALTER TABLE `user` ADD COLUMN `notify_device_groups` varchar(500) DEFAULT NULL;',
        'SELECT "Column `notify_device_groups` already exists in `user`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'forward'
              AND column_name = 'speed_limit'
        ),
        'ALTER TABLE `forward` ADD COLUMN `speed_limit` int(11) NOT NULL DEFAULT 0;',
        'SELECT "Column `speed_limit` already exists in `forward`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- node 表新增 proxy：节点连接面板使用的 SOCKS5 代理，如 socks5://user:pass@host:port，为空表示直连
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'node' AND column_name = 'proxy'
        ),
        'ALTER TABLE `node` ADD COLUMN `proxy` varchar(500) DEFAULT NULL COMMENT "节点连接面板使用的 SOCKS5 代理";',
        'SELECT "Column `proxy` already exists in `node`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- orders 表新增 pay_amount：充值订单实付金额（含手续费）
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'pay_amount'
        ),
        'ALTER TABLE `orders` ADD COLUMN `pay_amount` decimal(10,2) DEFAULT NULL COMMENT "充值订单实付金额（含手续费）";',
        'SELECT "Column `pay_amount` already exists in `orders`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- orders 表新增 pay_type：充值订单付款方式
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'pay_type'
        ),
        'ALTER TABLE `orders` ADD COLUMN `pay_type` varchar(20) DEFAULT NULL COMMENT "充值订单付款方式";',
        'SELECT "Column `pay_type` already exists in `orders`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- device_group 表新增 allowed_out_group_ids：入口设备组限制可选的出口设备组（英文逗号分隔的 ID），为空表示不限制
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'device_group' AND column_name = 'allowed_out_group_ids'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `allowed_out_group_ids` varchar(500) DEFAULT NULL COMMENT "限制出口：允许使用的出口设备组ID，英文逗号分隔，为空不限制";',
        'SELECT "Column `allowed_out_group_ids` already exists in `device_group`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- device_group 表新增 allowed_in_group_ids：出口设备组限制可搭配的入口设备组（英文逗号分隔的 ID），为空表示不限制
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'device_group' AND column_name = 'allowed_in_group_ids'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `allowed_in_group_ids` varchar(500) DEFAULT NULL COMMENT "限制入口：允许使用的入口设备组ID，英文逗号分隔，为空不限制";',
        'SELECT "Column `allowed_in_group_ids` already exists in `device_group`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- device_group 表新增 udp_source_in_out：入口设备组开启后，UDP 服务监听每个网卡的 IP 地址，实现 UDP 源进源出
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'device_group' AND column_name = 'udp_source_in_out'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `udp_source_in_out` tinyint(1) NOT NULL DEFAULT 0 COMMENT "UDP源进源出：1-入口UDP监听每个网卡的IP";',
        'SELECT "Column `udp_source_in_out` already exists in `device_group`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- device_group 表新增 direct_forward_mode：入口直出策略（0-禁止直接转发，1-可选，2-强制），默认 1 与旧版行为一致
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'device_group' AND column_name = 'direct_forward_mode'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `direct_forward_mode` tinyint(1) NOT NULL DEFAULT 1 COMMENT "直接转发策略：0-禁止，1-可选，2-强制";',
        'SELECT "Column `direct_forward_mode` already exists in `device_group`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- device_group 表新增 failover_group_id：出口设备组的故障转移组（备用出口设备组 ID），为空表示无
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'device_group' AND column_name = 'failover_group_id'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `failover_group_id` bigint(20) DEFAULT NULL COMMENT "故障转移组：备用出口设备组ID，为空表示无";',
        'SELECT "Column `failover_group_id` already exists in `device_group`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- forward 表新增 backup_out_node_ids：出口设备组配置了故障转移组时，规则创建/更新时实际部署的备用出口节点（英文逗号分隔，按优先级），
-- 暂停、恢复、删除时按它处理，不受之后修改故障转移组设置的影响
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'forward' AND column_name = 'backup_out_node_ids'
        ),
        'ALTER TABLE `forward` ADD COLUMN `backup_out_node_ids` varchar(100) DEFAULT NULL COMMENT "故障转移：实际部署的备用出口节点ID，英文逗号分隔，按优先级";',
        'SELECT "Column `backup_out_node_ids` already exists in `forward`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- package_plan 套餐类型：原 normal 拆为 traffic（不限时流量包）、traffic_stack（不限时流量包，可叠加）、monthly（月付）、daily（日付），
-- duration_days 改作时长倍数（月付为月数，日付为天数）。旧套餐有效天数大于 0 的改为日付（天数不变），否则改为不限时流量包；
-- 购买效果与原来一致
UPDATE `package_plan` SET `type` = 'daily' WHERE (`type` = 'normal' OR `type` = '' OR `type` IS NULL) AND `duration_days` > 0;
UPDATE `package_plan` SET `type` = 'traffic', `duration_days` = 0 WHERE `type` = 'normal' OR `type` = '' OR `type` IS NULL;
ALTER TABLE `package_plan` ALTER COLUMN `type` SET DEFAULT 'traffic';

-- 永久（不限时）套餐的到期时间由 2099-12-31 23:59:59（4102415999000）改为 9999-09-09 08:09:09（UTC+8，253392451749000）
UPDATE `user` SET `exp_time` = 253392451749000 WHERE `exp_time` = 4102415999000;

-- forward 表新增 chain_hops：出口是链式出口设备组时，规则创建/更新时实际部署的路径（JSON 数组，每一跳的节点、设备组、端口、协议），
-- 暂停、恢复、删除、重新推送都按它处理，不受之后修改链式出口配置的影响
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'forward' AND column_name = 'chain_hops'
        ),
        'ALTER TABLE `forward` ADD COLUMN `chain_hops` varchar(1000) DEFAULT NULL COMMENT "链式出口：实际部署的路径（JSON，每一跳的节点、设备组、端口、协议）";',
        'SELECT "Column `chain_hops` already exists in `forward`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 清理已移除的节点组，并保留演示账号对用户组其他字段的撤销记录
DELETE FROM demo_change_log WHERE table_name IN ('node_group', 'node_group_relation');
UPDATE demo_change_log
SET before_json = JSON_REMOVE(before_json, '$.node_group_ids'),
    after_json = JSON_REMOVE(after_json, '$.node_group_ids')
WHERE table_name = 'user_group'
  AND (JSON_CONTAINS_PATH(before_json, 'one', '$.node_group_ids')
       OR JSON_CONTAINS_PATH(after_json, 'one', '$.node_group_ids'));

SET @sql = (
    SELECT IF(
        EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'user_group' AND column_name = 'node_group_ids'
        ),
        'ALTER TABLE user_group DROP COLUMN node_group_ids',
        'SELECT 1'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

DROP TABLE IF EXISTS node_group_relation, node_group;

-- 只移除已下线的权限项；仅有该权限的账号保留空串，NULL 仍表示默认权限。
UPDATE `user`
SET menu_permissions = TRIM(BOTH ',' FROM REPLACE(CONCAT(',', menu_permissions, ','), ',nodeGroup,', ','))
WHERE FIND_IN_SET('nodeGroup', menu_permissions) > 0;
UPDATE `user`
SET demo_areas = TRIM(BOTH ',' FROM REPLACE(CONCAT(',', demo_areas, ','), ',nodeGroup,', ','))
WHERE FIND_IN_SET('nodeGroup', demo_areas) > 0;

-- 演示还原也使用相同的权限列表，保留同一条记录中的其他改动。
UPDATE demo_change_log
SET before_json = JSON_REPLACE(before_json, '$.menu_permissions',
    TRIM(BOTH ',' FROM REPLACE(CONCAT(',', JSON_UNQUOTE(JSON_EXTRACT(before_json, '$.menu_permissions')), ','), ',nodeGroup,', ',')))
WHERE table_name = 'user' AND FIND_IN_SET('nodeGroup', JSON_UNQUOTE(JSON_EXTRACT(before_json, '$.menu_permissions'))) > 0;
UPDATE demo_change_log
SET after_json = JSON_REPLACE(after_json, '$.menu_permissions',
    TRIM(BOTH ',' FROM REPLACE(CONCAT(',', JSON_UNQUOTE(JSON_EXTRACT(after_json, '$.menu_permissions')), ','), ',nodeGroup,', ',')))
WHERE table_name = 'user' AND FIND_IN_SET('nodeGroup', JSON_UNQUOTE(JSON_EXTRACT(after_json, '$.menu_permissions'))) > 0;
UPDATE demo_change_log
SET before_json = JSON_REPLACE(before_json, '$.demo_areas',
    TRIM(BOTH ',' FROM REPLACE(CONCAT(',', JSON_UNQUOTE(JSON_EXTRACT(before_json, '$.demo_areas')), ','), ',nodeGroup,', ',')))
WHERE table_name = 'user' AND FIND_IN_SET('nodeGroup', JSON_UNQUOTE(JSON_EXTRACT(before_json, '$.demo_areas'))) > 0;
UPDATE demo_change_log
SET after_json = JSON_REPLACE(after_json, '$.demo_areas',
    TRIM(BOTH ',' FROM REPLACE(CONCAT(',', JSON_UNQUOTE(JSON_EXTRACT(after_json, '$.demo_areas')), ','), ',nodeGroup,', ',')))
WHERE table_name = 'user' AND FIND_IN_SET('nodeGroup', JSON_UNQUOTE(JSON_EXTRACT(after_json, '$.demo_areas'))) > 0;

-- node 表新增 last_info / offline_time：设备离线保留期内，节点状态页继续显示离线前最后一次上报的状态
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'node' AND column_name = 'last_info'
        ),
        'ALTER TABLE `node` ADD COLUMN `last_info` text DEFAULT NULL COMMENT "离线前最后一次上报的状态（JSON）";',
        'SELECT "Column `last_info` already exists in `node`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'node' AND column_name = 'offline_time'
        ),
        'ALTER TABLE `node` ADD COLUMN `offline_time` bigint(20) DEFAULT NULL COMMENT "最近一次被标记为离线的时间（毫秒）";',
        'SELECT "Column `offline_time` already exists in `node`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- node_traffic_cycle 新增 last_boot_time：节点上报的开机时间，周期流量据此区分服务器重启和统计范围变化
-- （容器的虚拟网卡消失、节点程序升级后只统计物理网卡时读数会变小，不再当作重启把开机以来的流量重复累加）
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'node_traffic_cycle' AND column_name = 'last_boot_time'
        ),
        'ALTER TABLE `node_traffic_cycle` ADD COLUMN `last_boot_time` bigint(20) DEFAULT NULL COMMENT "节点上次上报的开机时间（Unix 秒）";',
        'SELECT "Column `last_boot_time` already exists in `node_traffic_cycle`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- user 新增 sub_token：订阅流量查询地址（openApi/subStore?token=...）用的 Token，地址里不再需要账号密码；可在个人中心重置
SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'sub_token'
        ),
        'ALTER TABLE `user` ADD COLUMN `sub_token` varchar(64) DEFAULT NULL COMMENT "订阅流量查询地址用的 Token，可在个人中心重置";',
        'SELECT "Column `sub_token` already exists in `user`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.statistics
            WHERE table_schema = DATABASE() AND table_name = 'user' AND index_name = 'uk_user_sub_token'
        ),
        'ALTER TABLE `user` ADD UNIQUE KEY `uk_user_sub_token` (`sub_token`);',
        'SELECT "Index `uk_user_sub_token` already exists in `user`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'session_version'
        ),
        'ALTER TABLE `user` ADD COLUMN `session_version` varchar(36) DEFAULT NULL',
        'SELECT 1'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'last_flow_reset_at'
        ),
        'ALTER TABLE `user` ADD COLUMN `last_flow_reset_at` bigint(20) NOT NULL DEFAULT 0',
        'SELECT 1'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'user_tunnel' AND column_name = 'last_flow_reset_at'
        ),
        'ALTER TABLE `user_tunnel` ADD COLUMN `last_flow_reset_at` bigint(20) NOT NULL DEFAULT 0',
        'SELECT 1'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Existing rows have no checkpoint, so begin tracking at upgrade time without clearing existing balances.
UPDATE `user` SET `last_flow_reset_at` = UNIX_TIMESTAMP() * 1000 WHERE `last_flow_reset_at` = 0;
UPDATE `user_tunnel` SET `last_flow_reset_at` = UNIX_TIMESTAMP() * 1000 WHERE `last_flow_reset_at` = 0;


CREATE TABLE IF NOT EXISTS `flow_report_cursor` (
    `node_id` bigint(20) NOT NULL,
    `stream_id` char(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `last_sequence` bigint(20) NOT NULL,
    PRIMARY KEY (`node_id`, `stream_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `recharge_checkout_request` (
    `request_no` char(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `request_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `order_id` bigint(20) NOT NULL,
    PRIMARY KEY (`request_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `recharge_gateway_trade` (
    `gateway_scope` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `trade_no` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
    `order_id` bigint(20) NOT NULL,
    PRIMARY KEY (`gateway_scope`, `trade_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @sql = (SELECT IF(EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE table_schema = DATABASE() AND table_name = 'orders' AND index_name = 'idx_orders_type_trade_no'
), 'SELECT 1', 'ALTER TABLE `orders` ADD KEY `idx_orders_type_trade_no` (`type`,`trade_no`)'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS `flow_stream_cursor` (
    `stream_id` char(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `last_sequence` bigint(20) NOT NULL,
    PRIMARY KEY (`stream_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO `flow_stream_cursor` (`stream_id`, `last_sequence`)
SELECT `stream_id`, MAX(`last_sequence`) FROM `flow_report_cursor` GROUP BY `stream_id`
ON DUPLICATE KEY UPDATE `last_sequence` = GREATEST(`flow_stream_cursor`.`last_sequence`, VALUES(`last_sequence`));

SET @sql = (SELECT IF(EXISTS (
    SELECT 1 FROM information_schema.STATISTICS
    WHERE table_schema = DATABASE() AND table_name = 'orders' AND index_name = 'idx_orders_user_type_id'
), 'SELECT 1', 'ALTER TABLE `orders` ADD KEY `idx_orders_user_type_id` (`user_id`,`type`,`id`)'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS `hourly_billed_flow` (
    `user_id` int(10) NOT NULL,
    `bucket_start` bigint(20) NOT NULL,
    `time` varchar(5) NOT NULL,
    `flow` bigint(20) NOT NULL,
    `total_flow` bigint(20) NOT NULL,
    PRIMARY KEY (`user_id`, `bucket_start`),
    KEY `idx_hourly_flow_bucket` (`bucket_start`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'payment_verification'
    ), 'ALTER TABLE `orders` ADD COLUMN `payment_verification` TEXT NULL', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'forward' AND column_name = 'last_flow_reset_at'
    ), 'ALTER TABLE `forward` ADD COLUMN `last_flow_reset_at` BIGINT NOT NULL DEFAULT 0', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS `flow_billing_history` (
    `source_type` varchar(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `source_id` bigint(20) NOT NULL,
    `effective_at` bigint(20) NOT NULL,
    `single_direction` tinyint(1) NOT NULL,
    `multiplier` decimal(16,6) NOT NULL,
    PRIMARY KEY (`source_type`, `source_id`, `effective_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'node' AND column_name = 'settings_revision'
    ), 'ALTER TABLE `node` ADD COLUMN `settings_revision` BIGINT NOT NULL DEFAULT 0', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS `forward_flow_route` (
    `forward_id` bigint(20) NOT NULL,
    `effective_at` bigint(20) NOT NULL,
    `tunnel_id` int NULL,
    `in_device_group_id` bigint(20) NULL,
    `entry_node_id` bigint(20) NULL,
    `single_direction` tinyint(1) NOT NULL,
    `multiplier` decimal(16,6) NOT NULL,
    PRIMARY KEY (`forward_id`, `effective_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `device_group_flow_entry` (
    `device_group_id` bigint(20) NOT NULL,
    `effective_at` bigint(20) NOT NULL,
    `entry_node_id` bigint(20) NULL,
    PRIMARY KEY (`device_group_id`, `effective_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `deleted_forward_flow` (
    `forward_id` bigint(20) NOT NULL,
    `user_id` int(10) NOT NULL,
    `tunnel_id` int NULL,
    `in_device_group_id` bigint(20) NULL,
    `entry_node_id` bigint(20) NULL,
    `single_direction` tinyint(1) NOT NULL,
    `multiplier` decimal(16,6) NOT NULL,
    `deleted_at` bigint(20) NOT NULL,
    PRIMARY KEY (`forward_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `node_traffic_spool_alias` (
    `node_id` bigint(20) NOT NULL,
    `spool_id` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (`node_id`, `spool_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE table_schema = DATABASE() AND table_name = 'forward' AND column_name = 'exit_protocol'
    ), 'ALTER TABLE `forward` ADD COLUMN `exit_protocol` varchar(20) DEFAULT NULL', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Reconcile previously installed device rules before recording their applied protocol.
SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE table_schema = DATABASE() AND table_name = 'forward' AND column_name = 'device_config_synced'
    ), 'ALTER TABLE `forward` ADD COLUMN `device_config_synced` tinyint(1) NOT NULL DEFAULT 0', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS `node_traffic_spool_token` (
    `node_id` bigint(20) NOT NULL,
    `token_fingerprint` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (`node_id`, `token_fingerprint`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `forward_import_request` (
    `actor_id` int NOT NULL,
    `request_id` char(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `request_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `sync_pending` tinyint(1) NOT NULL DEFAULT 0,
    PRIMARY KEY (`actor_id`, `request_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 保存下单时的原始名称，旧订单继续使用原摘要。
SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'display_name'
    ), 'ALTER TABLE `orders` ADD COLUMN `display_name` varchar(200) DEFAULT NULL', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 套餐说明
SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'package_plan' AND column_name = 'description'
    ), 'ALTER TABLE `package_plan` ADD COLUMN `description` varchar(1000) DEFAULT NULL', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'inviter_id'
    ), 'ALTER TABLE `user` ADD COLUMN `inviter_id` int DEFAULT NULL', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'invite_code' AND column_name = 'inviter_id'
    ), 'ALTER TABLE `invite_code` ADD COLUMN `inviter_id` int DEFAULT NULL', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE()
        AND table_name = 'user' AND index_name = 'idx_user_inviter'
    ), 'ALTER TABLE `user` ADD INDEX `idx_user_inviter` (`inviter_id`)', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE()
        AND table_name = 'invite_code' AND index_name = 'idx_invite_code_inviter'
    ), 'ALTER TABLE `invite_code` ADD INDEX `idx_invite_code_inviter` (`inviter_id`)', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- Older panels stored this switch without enforcing it. Only normalize it on the first
-- installation of registration verification. Later upgrades preserve the administrator's policy.
SET @legacy_invite_verification = NOT EXISTS (
    SELECT 1 FROM information_schema.tables
    WHERE table_schema = DATABASE() AND table_name = 'invite_telegram_verification'
);
SET @invite_bot_configured = (
    EXISTS (SELECT 1 FROM `config` WHERE `name` = 'telegram_enabled' AND BINARY `value` = 'true')
    AND EXISTS (SELECT 1 FROM `config` WHERE `name` = 'telegram_bot_token' AND `value` REGEXP '[^[:space:]]')
);
UPDATE `config` SET `value` = 'false', `time` = UNIX_TIMESTAMP() * 1000.0
WHERE `name` = 'invite_require_telegram' AND BINARY `value` = 'true'
  AND @legacy_invite_verification AND NOT @invite_bot_configured;
SELECT '旧版邀请注册尚未配置 Telegram 机器人，已关闭旧验证开关。启用机器人后可在邀请设置中重新开启。' AS migration_notice
WHERE ROW_COUNT() > 0;
SELECT '邀请注册要求 Telegram 验证，但机器人未配置。请在推送通知中启用机器人，或由管理员关闭邀请验证。' AS migration_notice
WHERE NOT @legacy_invite_verification AND NOT @invite_bot_configured
  AND EXISTS (SELECT 1 FROM `config` WHERE `name` = 'invite_require_telegram' AND BINARY `value` = 'true');

CREATE TABLE IF NOT EXISTS `invite_telegram_verification` (
  `chat_id` varchar(32) NOT NULL PRIMARY KEY,
  `code_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `expires_at` bigint NOT NULL,
  UNIQUE KEY `unique_invite_telegram_hash` (`code_hash`),
  KEY `idx_invite_telegram_expiry` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM information_schema.statistics WHERE table_schema = DATABASE()
        AND table_name = 'orders' AND index_name = 'idx_order_commission_retry'
    ), 'ALTER TABLE `orders` ADD INDEX `idx_order_commission_retry` (`type`,`order_status`,`id`)', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
