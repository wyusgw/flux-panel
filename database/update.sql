SET @sql = IF(EXISTS (
    SELECT 1 FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'user' AND index_name = 'uk_user_login'
), 'SELECT 1', 'ALTER TABLE `user` ADD UNIQUE KEY `uk_user_login` (`user`)');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;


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

UPDATE `node`
SET `server_ip` = `ip`
WHERE `server_ip` IS NULL;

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

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'node'
        AND column_name = 'port_sta'
    ),
    'ALTER TABLE `node` ADD COLUMN `port_sta` INT(10) DEFAULT 1000;',
    'SELECT "Column `port_sta` already exists in `node`";'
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
        AND column_name = 'port_end'
    ),
    'ALTER TABLE `node` ADD COLUMN `port_end` INT(10) DEFAULT 65535;',
    'SELECT "Column `port_end` already exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE `node`
SET `port_sta` = COALESCE(`port_sta`, 1000), `port_end` = COALESCE(`port_end`, 65535)
WHERE `port_sta` IS NULL OR `port_end` IS NULL;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'node'
        AND column_name = 'port_ranges'
    ),
    'ALTER TABLE `node` ADD COLUMN `port_ranges` TEXT NULL;',
    'SELECT "Column `port_ranges` already exists in `node`";'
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
        AND column_name = 'http'
    ),
    'ALTER TABLE `node` ADD COLUMN `http` INT(10) DEFAULT 0;',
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
    'ALTER TABLE `node` ADD COLUMN `tls` INT(10) DEFAULT 0;',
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
    'ALTER TABLE `node` ADD COLUMN `socks` INT(10) DEFAULT 0;',
    'SELECT "Column `socks` already exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE `node`
SET `http` = IFNULL(`http`, 0),
    `tls` = IFNULL(`tls`, 0),
    `socks` = IFNULL(`socks`, 0);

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

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'tunnel'
        AND column_name = 'traffic_ratio'
    ),
    'ALTER TABLE `tunnel` ADD COLUMN `traffic_ratio` DECIMAL(5,1) DEFAULT 1.0;',
    'SELECT "Column `traffic_ratio` already exists in `tunnel`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE `tunnel`
SET `traffic_ratio` = 1.0
WHERE `traffic_ratio` IS NULL;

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

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'strategy'
    ),
    'ALTER TABLE `forward` ADD COLUMN `strategy` VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT "fifo";',
    'SELECT "Column `strategy` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE `forward`
SET `strategy` = 'fifo'
WHERE `strategy` IS NULL;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'inx'
    ),
    'ALTER TABLE `forward` ADD COLUMN `inx` INT(10) DEFAULT 0;',
    'SELECT "Column `inx` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE `forward`
SET `inx` = 0
WHERE `inx` IS NULL;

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

SET @old_config_exists = (SELECT COUNT(*) FROM information_schema.TABLES WHERE table_schema = DATABASE() AND table_name = 'vite_config');
SET @new_config_exists = (SELECT COUNT(*) FROM information_schema.TABLES WHERE table_schema = DATABASE() AND table_name = 'config');

SET @sql = IF(@old_config_exists = 1 AND @new_config_exists = 0,
  'RENAME TABLE `vite_config` TO `config`',
  'SELECT "Table `vite_config` rename skipped"');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS `config` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `name` varchar(200) NOT NULL,
  `value` longtext NOT NULL,
  `time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `unique_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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

CREATE TABLE IF NOT EXISTS `statistics_flow` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT,
  `user_id` int(10) NOT NULL,
  `flow` bigint(20) NOT NULL,
  `total_flow` bigint(20) NOT NULL,
  `time` varchar(100) NOT NULL,
  `created_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'statistics_flow'
        AND column_name = 'created_time'
    ),
    'ALTER TABLE `statistics_flow` ADD COLUMN `created_time` BIGINT(20) NOT NULL DEFAULT 0;',
    'SELECT "Column `created_time` already exists in `statistics_flow`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE `statistics_flow`
SET `created_time` = UNIX_TIMESTAMP() * 1000
WHERE `created_time` = 0 OR `created_time` IS NULL;

CREATE TABLE IF NOT EXISTS `user_group` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `name` varchar(200) DEFAULT NULL,
  `sort` int(10) NOT NULL DEFAULT 0,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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

ALTER TABLE `package_plan` MODIFY COLUMN `traffic` DECIMAL(12,2) NOT NULL DEFAULT 0.00;
ALTER TABLE `user` MODIFY COLUMN `flow` DECIMAL(12,2) NOT NULL;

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

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'user'
        AND column_name = 'wallet_balance'
    ),
    'ALTER TABLE `user` ADD COLUMN `wallet_balance` DECIMAL(20,2) NOT NULL DEFAULT 0.00;',
    'SELECT "Column `wallet_balance` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(EXISTS (
  SELECT 1 FROM information_schema.COLUMNS
  WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'wallet_balance'
    AND numeric_precision < 20 AND numeric_scale = 2
), 'ALTER TABLE `user` MODIFY COLUMN `wallet_balance` DECIMAL(20,2) NOT NULL DEFAULT 0.00', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'user'
        AND column_name = 'auto_renew'
    ),
    'ALTER TABLE `user` ADD COLUMN `auto_renew` INT(10) NOT NULL DEFAULT 0;',
    'SELECT "Column `auto_renew` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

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

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1
      FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE()
        AND table_name = 'forward'
        AND column_name = 'accept_proxy_protocol'
    ),
    'ALTER TABLE `forward` ADD COLUMN `accept_proxy_protocol` INT(10) NOT NULL DEFAULT 0;',
    'SELECT "Column `accept_proxy_protocol` already exists in `forward`";'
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
        AND table_name = 'forward'
        AND column_name = 'send_proxy_protocol'
    ),
    'ALTER TABLE `forward` ADD COLUMN `send_proxy_protocol` INT(10) NOT NULL DEFAULT 0;',
    'SELECT "Column `send_proxy_protocol` already exists in `forward`";'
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
        AND table_name = 'forward'
        AND column_name = 'ip_limit'
    ),
    'ALTER TABLE `forward` ADD COLUMN `ip_limit` INT(10) NOT NULL DEFAULT 0;',
    'SELECT "Column `ip_limit` already exists in `forward`";'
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
        AND table_name = 'forward'
        AND column_name = 'conn_limit'
    ),
    'ALTER TABLE `forward` ADD COLUMN `conn_limit` INT(10) NOT NULL DEFAULT 0;',
    'SELECT "Column `conn_limit` already exists in `forward`";'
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
        AND table_name = 'package_plan'
        AND column_name = 'duration_days'
    ),
    'ALTER TABLE `package_plan` ADD COLUMN `duration_days` INT(10) NOT NULL DEFAULT 0;',
    'SELECT "Column `duration_days` already exists in `package_plan`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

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

ALTER TABLE `device_group` MODIFY `node_id` bigint(20) DEFAULT NULL;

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

CREATE TABLE IF NOT EXISTS `user_daily_raw_flow` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `user_id` int(10) NOT NULL,
  `day` varchar(10) NOT NULL,
  `raw_bytes` bigint(20) NOT NULL DEFAULT '0',
  `updated_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uniq_user_day` (`user_id`,`day`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE `user_tunnel`
  MODIFY `num` int(10) DEFAULT NULL,
  MODIFY `flow` decimal(12,2) DEFAULT NULL,
  MODIFY `flow_reset_time` bigint(20) DEFAULT NULL,
  MODIFY `exp_time` bigint(20) DEFAULT NULL;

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

ALTER TABLE `user` MODIFY `exp_time` bigint(20) DEFAULT NULL;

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

DROP TABLE IF EXISTS `forward_sync_queue`;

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

UPDATE `device_group` SET `single_tunnel_group_id` = NULL
WHERE `single_tunnel_group_id` IS NOT NULL AND NOT EXISTS (
  SELECT 1 FROM `single_tunnel_group` g
  WHERE g.id = `device_group`.`single_tunnel_group_id` AND g.owner_user_id IS NOT NULL
);
DELETE FROM `single_tunnel_group` WHERE owner_user_id IS NULL;

CREATE TABLE IF NOT EXISTS `device_group_user_group_relation` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `device_group_id` bigint(20) NOT NULL,
  `user_group_id` bigint(20) NOT NULL,
  `created_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_device_group_user_group_relation_group` (`device_group_id`),
  KEY `idx_device_group_user_group_relation_user_group` (`user_group_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'notify_renew_mode'
    ),
    'ALTER TABLE `user` ADD COLUMN `notify_renew_mode` tinyint(4) NOT NULL DEFAULT 1;',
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
    'ALTER TABLE `user` ADD COLUMN `notify_expiry_mode` tinyint(4) NOT NULL DEFAULT 1;',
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
    'ALTER TABLE `user` ADD COLUMN `notify_flow_mode` tinyint(4) NOT NULL DEFAULT 1;',
    'SELECT "Column `notify_flow_mode` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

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

CREATE TABLE IF NOT EXISTS `node_daily_raw_flow` (
  `id` int(10) NOT NULL AUTO_INCREMENT,
  `node_id` bigint(20) NOT NULL,
  `day` varchar(10) NOT NULL,
  `raw_bytes` bigint(20) NOT NULL DEFAULT '0',
  `updated_time` bigint(20) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uniq_node_day` (`node_id`,`day`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'flow_reset_clock'
    ),
    'ALTER TABLE `user` ADD COLUMN `flow_reset_clock` varchar(5) NOT NULL DEFAULT "00:00";',
    'SELECT "Column `flow_reset_clock` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'package_plan' AND column_name = 'flow_reset_time'
    ),
    'ALTER TABLE `package_plan` ADD COLUMN `flow_reset_time` bigint(20) NOT NULL DEFAULT -1;',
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
    'ALTER TABLE `package_plan` ADD COLUMN `flow_reset_clock` varchar(5) NOT NULL DEFAULT "00:00";',
    'SELECT "Column `flow_reset_clock` already exists in `package_plan`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'forward' AND column_name = 'weights'
    ),
    'ALTER TABLE `forward` ADD COLUMN `weights` VARCHAR(500) DEFAULT NULL;',
    'SELECT "Column `weights` already exists in `forward`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'demo_mode'
    ),
    'ALTER TABLE `user` ADD COLUMN `demo_mode` tinyint(4) NOT NULL DEFAULT 0;',
    'SELECT "Column `demo_mode` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;


SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'demo_areas'
    ),
    'ALTER TABLE `user` ADD COLUMN `demo_areas` varchar(255) DEFAULT NULL;',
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
    'ALTER TABLE `user` ADD COLUMN `demo_restore_time` varchar(5) DEFAULT NULL;',
    'SELECT "Column `demo_restore_time` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

ALTER TABLE `user` MODIFY COLUMN `demo_areas` varchar(255) DEFAULT NULL;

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

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'node' AND column_name = 'ss'
    ),
    'ALTER TABLE `node` ADD COLUMN `ss` int(10) NOT NULL DEFAULT 0;',
    'SELECT "Column `ss` already exists in `node`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'menu_permissions'
    ),
    'ALTER TABLE `user` ADD COLUMN `menu_permissions` varchar(500) DEFAULT NULL;',
    'SELECT "Column `menu_permissions` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
  SELECT IF(
    NOT EXISTS (
      SELECT 1 FROM information_schema.COLUMNS
      WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'remark'
    ),
    'ALTER TABLE `user` ADD COLUMN `remark` varchar(500) DEFAULT NULL;',
    'SELECT "Column `remark` already exists in `user`";'
  )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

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

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE()
              AND table_name = 'device_group'
              AND column_name = 'config'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `config` LONGTEXT;',
        'SELECT "Column `config` already exists in `device_group`";'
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
              AND column_name = 'disable_reason'
        ),
        'ALTER TABLE `user` ADD COLUMN `disable_reason` INT(10) NOT NULL DEFAULT 0;',
        'SELECT "Column `disable_reason` already exists in `user`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE `user` SET `status` = 1, `disable_reason` = 0
WHERE `status` = 0 AND `disable_reason` = 2;
UPDATE `user` SET `disable_reason` = 1
WHERE `status` = 0 AND `disable_reason` = 0;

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
              AND column_name = 'panel_language'
        ),
        'ALTER TABLE `user` ADD COLUMN `panel_language` varchar(8) DEFAULT NULL;',
        'SELECT "Column `panel_language` already exists in `user`";'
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

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'node' AND column_name = 'proxy'
        ),
        'ALTER TABLE `node` ADD COLUMN `proxy` varchar(500) DEFAULT NULL;',
        'SELECT "Column `proxy` already exists in `node`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'pay_amount'
        ),
        'ALTER TABLE `orders` ADD COLUMN `pay_amount` decimal(10,2) DEFAULT NULL;',
        'SELECT "Column `pay_amount` already exists in `orders`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'pay_type'
        ),
        'ALTER TABLE `orders` ADD COLUMN `pay_type` varchar(20) DEFAULT NULL;',
        'SELECT "Column `pay_type` already exists in `orders`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'device_group' AND column_name = 'allowed_out_group_ids'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `allowed_out_group_ids` varchar(500) DEFAULT NULL;',
        'SELECT "Column `allowed_out_group_ids` already exists in `device_group`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'device_group' AND column_name = 'allowed_in_group_ids'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `allowed_in_group_ids` varchar(500) DEFAULT NULL;',
        'SELECT "Column `allowed_in_group_ids` already exists in `device_group`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'device_group' AND column_name = 'udp_source_in_out'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `udp_source_in_out` tinyint(1) NOT NULL DEFAULT 0;',
        'SELECT "Column `udp_source_in_out` already exists in `device_group`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'device_group' AND column_name = 'direct_forward_mode'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `direct_forward_mode` tinyint(1) NOT NULL DEFAULT 1;',
        'SELECT "Column `direct_forward_mode` already exists in `device_group`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'device_group' AND column_name = 'failover_group_id'
        ),
        'ALTER TABLE `device_group` ADD COLUMN `failover_group_id` bigint(20) DEFAULT NULL;',
        'SELECT "Column `failover_group_id` already exists in `device_group`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'forward' AND column_name = 'backup_out_node_ids'
        ),
        'ALTER TABLE `forward` ADD COLUMN `backup_out_node_ids` varchar(100) DEFAULT NULL;',
        'SELECT "Column `backup_out_node_ids` already exists in `forward`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

UPDATE `package_plan` SET `type` = 'daily' WHERE (`type` = 'normal' OR `type` = '' OR `type` IS NULL) AND `duration_days` > 0;
UPDATE `package_plan` SET `type` = 'traffic', `duration_days` = 0 WHERE `type` = 'normal' OR `type` = '' OR `type` IS NULL;
ALTER TABLE `package_plan` ALTER COLUMN `type` SET DEFAULT 'traffic';

UPDATE `user` SET `exp_time` = 253392451749000 WHERE `exp_time` = 4102415999000;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'forward' AND column_name = 'chain_hops'
        ),
        'ALTER TABLE `forward` ADD COLUMN `chain_hops` varchar(1000) DEFAULT NULL;',
        'SELECT "Column `chain_hops` already exists in `forward`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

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

CREATE TABLE IF NOT EXISTS `node_group` (
  `id` int NOT NULL AUTO_INCREMENT PRIMARY KEY,
  `name` varchar(200) DEFAULT NULL,
  `sort` int NOT NULL DEFAULT 0,
  `created_time` bigint NOT NULL,
  `updated_time` bigint DEFAULT NULL,
  `status` int NOT NULL DEFAULT 1
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `node_group_relation` (
  `id` int NOT NULL AUTO_INCREMENT PRIMARY KEY,
  `node_group_id` bigint NOT NULL,
  `node_id` bigint NOT NULL,
  `created_time` bigint NOT NULL,
  UNIQUE KEY `idx_node_group_member` (`node_group_id`, `node_id`),
  KEY `idx_node_memberships` (`node_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'node' AND column_name = 'last_info'
        ),
        'ALTER TABLE `node` ADD COLUMN `last_info` text DEFAULT NULL;',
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
        'ALTER TABLE `node` ADD COLUMN `offline_time` bigint(20) DEFAULT NULL;',
        'SELECT "Column `offline_time` already exists in `node`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'node_traffic_cycle' AND column_name = 'last_boot_time'
        ),
        'ALTER TABLE `node_traffic_cycle` ADD COLUMN `last_boot_time` bigint(20) DEFAULT NULL;',
        'SELECT "Column `last_boot_time` already exists in `node_traffic_cycle`";'
    )
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (
    SELECT IF(
        NOT EXISTS (
            SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'user' AND column_name = 'sub_token'
        ),
        'ALTER TABLE `user` ADD COLUMN `sub_token` varchar(64) DEFAULT NULL;',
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

SET @sql = (
    SELECT IF(NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'display_name'
    ), 'ALTER TABLE `orders` ADD COLUMN `display_name` varchar(200) DEFAULT NULL', 'SELECT 1')
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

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
FROM DUAL WHERE ROW_COUNT() > 0;
SELECT '邀请注册要求 Telegram 验证，但机器人未配置。请在推送通知中启用机器人，或由管理员关闭邀请验证。' AS migration_notice
FROM DUAL WHERE NOT @legacy_invite_verification AND NOT @invite_bot_configured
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

SET @sql = (SELECT IF(NOT EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
      AND table_name = 'package_plan' AND column_name = 'additional_group_ids'
), 'ALTER TABLE `package_plan` ADD COLUMN `additional_group_ids` TEXT AFTER `group_id`', 'SELECT 1'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(NOT EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
      AND table_name = 'user' AND column_name = 'additional_group_ids'
), 'ALTER TABLE `user` ADD COLUMN `additional_group_ids` TEXT AFTER `group_id`', 'SELECT 1'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(NOT EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
      AND table_name = 'package_plan' AND column_name = 'node_group_ids'
), 'ALTER TABLE `package_plan` ADD COLUMN `node_group_ids` TEXT AFTER `group_id`', 'SELECT 1'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS `device_category` (
  `id` int NOT NULL AUTO_INCREMENT PRIMARY KEY,
  `name` varchar(100) NOT NULL UNIQUE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @sql = (SELECT IF(NOT EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
      AND table_name = 'device_group' AND column_name = 'category_id'
), 'ALTER TABLE `device_group` ADD COLUMN `category_id` int NOT NULL DEFAULT 0', 'SELECT 1'));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'node' AND column_name = 'server_ip' AND data_type <> 'longtext'
), 'ALTER TABLE `node` MODIFY COLUMN `server_ip` LONGTEXT NOT NULL', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'tunnel' AND column_name = 'out_ip' AND data_type <> 'longtext'
), 'ALTER TABLE `tunnel` MODIFY COLUMN `out_ip` LONGTEXT NOT NULL', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(NOT EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'node' AND column_name = 'detected_ip'
), 'ALTER TABLE `node` ADD COLUMN `detected_ip` VARCHAR(45) DEFAULT NULL', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(NOT EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'node' AND column_name = 'public_ips'
), 'ALTER TABLE `node` ADD COLUMN `public_ips` VARCHAR(61) DEFAULT NULL', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(NOT EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'package_plan' AND column_name = 'user_speed_limit'
), 'ALTER TABLE `package_plan` ADD COLUMN `user_speed_limit` INT NOT NULL DEFAULT 0', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(NOT EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'package_plan' AND column_name = 'user_ip_limit'
), 'ALTER TABLE `package_plan` ADD COLUMN `user_ip_limit` INT NOT NULL DEFAULT 0', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = IF(NOT EXISTS (
    SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
    AND table_name = 'package_plan' AND column_name = 'user_conn_limit'
), 'ALTER TABLE `package_plan` ADD COLUMN `user_conn_limit` INT NOT NULL DEFAULT 0', 'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
