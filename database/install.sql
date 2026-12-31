SET SQL_MODE = "NO_AUTO_VALUE_ON_ZERO";
START TRANSACTION;
SET time_zone = "+00:00";

SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT;
SET @OLD_CHARACTER_SET_RESULTS=@@CHARACTER_SET_RESULTS;
SET @OLD_COLLATION_CONNECTION=@@COLLATION_CONNECTION;
SET NAMES utf8mb4;

CREATE TABLE `forward` (
  `id` int(10) NOT NULL,
  `user_id` int(10) NOT NULL,
  `user_name` varchar(100) NOT NULL,
  `name` varchar(100) NOT NULL,
  `tunnel_id` int(10) DEFAULT NULL,
  `in_port` int(10) NOT NULL,
  `out_port` int(10) DEFAULT NULL,
  `remote_addr` longtext NOT NULL,
  `strategy` varchar(100) NOT NULL DEFAULT 'fifo',
  `weights` varchar(500) DEFAULT NULL,
  `interface_name` varchar(200) DEFAULT NULL,
  `in_flow` bigint(20) NOT NULL DEFAULT '0',
  `out_flow` bigint(20) NOT NULL DEFAULT '0',
  `last_flow_reset_at` bigint(20) NOT NULL DEFAULT 0,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) NOT NULL,
  `status` int(10) NOT NULL,
  `inx` int(10) NOT NULL DEFAULT '0',
  `group_id` bigint(20) DEFAULT NULL,
  `accept_proxy_protocol` int(10) NOT NULL DEFAULT '0',
  `send_proxy_protocol` int(10) NOT NULL DEFAULT '0',
  `ip_limit` int(10) NOT NULL DEFAULT '0',
  `conn_limit` int(10) NOT NULL DEFAULT '0',
  `in_device_group_id` bigint(20) DEFAULT NULL,
  `out_device_group_id` bigint(20) DEFAULT NULL,
  `backup_out_node_ids` varchar(100) DEFAULT NULL,
  `chain_hops` varchar(1000) DEFAULT NULL,
  `exit_protocol` varchar(20) DEFAULT NULL,
  `device_config_synced` tinyint(1) NOT NULL DEFAULT 1,
  `speed_limit` int(11) NOT NULL DEFAULT '0'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `device_category` (
  `id` int NOT NULL AUTO_INCREMENT PRIMARY KEY,
  `name` varchar(100) NOT NULL UNIQUE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `device_group` (
  `category_id` int NOT NULL DEFAULT 0,
  `id` int(10) NOT NULL,
  `name` varchar(200) NOT NULL,
  `node_id` bigint(20) DEFAULT NULL,
  `direction` varchar(20) NOT NULL DEFAULT 'inbound',
  `protocol` varchar(20) NOT NULL DEFAULT 'tls',
  `owner_user_id` bigint(20) DEFAULT NULL,
  `single_tunnel_group_id` int(10) DEFAULT NULL,
  `shared` tinyint(1) NOT NULL DEFAULT '0',
  `ratio` decimal(10,2) NOT NULL DEFAULT '1.00',
  `hide_in_probe` int(10) NOT NULL DEFAULT '0',
  `remark` varchar(500) DEFAULT NULL,
  `config` longtext,
  `allowed_out_group_ids` varchar(500) DEFAULT NULL,
  `direct_forward_mode` tinyint(1) NOT NULL DEFAULT '1',
  `udp_source_in_out` tinyint(1) NOT NULL DEFAULT '0',
  `failover_group_id` bigint(20) DEFAULT NULL,
  `allowed_in_group_ids` varchar(500) DEFAULT NULL,
  `sort` int(10) NOT NULL DEFAULT '0',
  `offline_grace_enabled` tinyint(1) DEFAULT NULL,
  `offline_grace_seconds` int(10) DEFAULT NULL,
  `offline_retain_enabled` tinyint(1) DEFAULT NULL,
  `offline_retain_seconds` int(10) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `device_group_chain_hop` (
  `id` int(10) NOT NULL,
  `device_group_id` bigint(20) NOT NULL,
  `hop_order` int(10) NOT NULL,
  `target_device_group_id` bigint(20) NOT NULL,
  `mux` tinyint(1) NOT NULL DEFAULT '0',
  `created_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `device_group_user_group_relation` (
  `id` int(10) NOT NULL,
  `device_group_id` bigint(20) NOT NULL,
  `user_group_id` bigint(20) NOT NULL,
  `created_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `user_daily_raw_flow` (
  `id` int(10) NOT NULL,
  `user_id` int(10) NOT NULL,
  `day` varchar(10) NOT NULL,
  `raw_bytes` bigint(20) NOT NULL DEFAULT '0',
  `updated_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `node_daily_raw_flow` (
  `id` int(10) NOT NULL,
  `node_id` bigint(20) NOT NULL,
  `day` varchar(10) NOT NULL,
  `raw_bytes` bigint(20) NOT NULL DEFAULT '0',
  `updated_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `node_traffic_cycle` (
  `id` int(10) NOT NULL,
  `node_id` bigint(20) NOT NULL,
  `cycle_start` bigint(20) NOT NULL,
  `up_bytes` bigint(20) NOT NULL DEFAULT '0',
  `down_bytes` bigint(20) NOT NULL DEFAULT '0',
  `last_raw_up` bigint(20) NOT NULL DEFAULT '0',
  `last_raw_down` bigint(20) NOT NULL DEFAULT '0',
  `last_boot_time` bigint(20) DEFAULT NULL,
  `updated_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `forward_group` (
  `id` int(10) NOT NULL,
  `user_id` int(10) DEFAULT NULL,
  `name` varchar(200) NOT NULL,
  `sort` int(10) NOT NULL DEFAULT '0',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `node` (
  `id` int(10) NOT NULL,
  `name` varchar(100) NOT NULL,
  `secret` varchar(100) NOT NULL,
  `ip` longtext,
  `server_ip` longtext NOT NULL,
  `detected_ip` varchar(45) DEFAULT NULL,
  `public_ips` varchar(61) DEFAULT NULL,
  `port_sta` int(10) NOT NULL,
  `port_end` int(10) NOT NULL,
  `port_ranges` text NULL,
  `version` varchar(100) DEFAULT NULL,
  `http` int(10) NOT NULL DEFAULT '0',
  `tls` int(10) NOT NULL DEFAULT '0',
  `socks` int(10) NOT NULL DEFAULT '0',
  `ss` int(10) NOT NULL DEFAULT '0',
  `proxy` varchar(500) DEFAULT NULL,
  `settings_revision` bigint(20) NOT NULL DEFAULT 0,
  `last_info` text DEFAULT NULL,
  `offline_time` bigint(20) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `speed_limit` (
  `id` int(10) NOT NULL,
  `name` varchar(100) NOT NULL,
  `speed` int(10) NOT NULL,
  `tunnel_id` int(10) NOT NULL,
  `tunnel_name` varchar(100) NOT NULL,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `statistics_flow` (
  `id` int(10) NOT NULL,
  `user_id` int(10) NOT NULL,
  `flow` bigint(20) NOT NULL,
  `total_flow` bigint(20) NOT NULL,
  `time` varchar(100) NOT NULL,
  `created_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `tunnel` (
  `id` int(10) NOT NULL,
  `name` varchar(100) NOT NULL,
  `traffic_ratio` decimal(10,1) NOT NULL DEFAULT '1.0',
  `in_node_id` int(10) NOT NULL,
  `in_ip` longtext NOT NULL,
  `out_node_id` int(10) NOT NULL,
  `out_ip` longtext NOT NULL,
  `type` int(10) NOT NULL,
  `protocol` varchar(10) NOT NULL DEFAULT 'tls',
  `flow` int(10) NOT NULL,
  `tcp_listen_addr` varchar(100) NOT NULL DEFAULT '[::]',
  `udp_listen_addr` varchar(100) NOT NULL DEFAULT '[::]',
  `interface_name` varchar(200) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) NOT NULL,
  `status` int(10) NOT NULL,
  `is_auto` int(10) NOT NULL DEFAULT '0'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `user` (
  `id` int(10) NOT NULL,
  `user` varchar(100) NOT NULL,
  `pwd` varchar(100) NOT NULL,
  `session_version` varchar(36) DEFAULT NULL,
  `role_id` int(10) NOT NULL,
  `exp_time` bigint(20) DEFAULT NULL,
  `flow` bigint(20) NOT NULL,
  `in_flow` bigint(20) NOT NULL DEFAULT '0',
  `out_flow` bigint(20) NOT NULL DEFAULT '0',
  `flow_reset_time` bigint(20) NOT NULL,
  `num` int(10) NOT NULL,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL,
  `disable_reason` int(10) NOT NULL DEFAULT '0',
  `group_id` bigint(20) DEFAULT NULL,
  `additional_group_ids` text DEFAULT NULL,
  `package_id` bigint(20) DEFAULT NULL,
  `inviter_id` int DEFAULT NULL,
  `wallet_balance` decimal(20,2) NOT NULL DEFAULT '0.00',
  `auto_renew` int(10) NOT NULL DEFAULT '0',
  `telegram_chat_id` varchar(64) DEFAULT NULL,
  `panel_language` varchar(8) DEFAULT NULL,
  `telegram_bind_code` varchar(16) DEFAULT NULL,
  `telegram_bind_time` bigint(20) DEFAULT NULL,
  `notify_payment_mode` tinyint(4) NOT NULL DEFAULT '0',
  `notify_device_mode` tinyint(4) NOT NULL DEFAULT '0',
  `notify_device_groups` varchar(500) DEFAULT NULL,
  `notify_renew_mode` tinyint(4) NOT NULL DEFAULT '1',
  `notify_expiry_mode` tinyint(4) NOT NULL DEFAULT '1',
  `notify_flow_mode` tinyint(4) NOT NULL DEFAULT '1',
  `telegram_last_expiry_reminder_date` varchar(10) DEFAULT NULL,
  `telegram_last_flow_reminder_date` varchar(10) DEFAULT NULL,
  `flow_reset_clock` varchar(5) NOT NULL DEFAULT '00:00',
  `last_flow_reset_at` bigint(20) NOT NULL DEFAULT 0,
  `demo_mode` tinyint(4) NOT NULL DEFAULT '0',
  `demo_areas` varchar(255) DEFAULT NULL,
  `demo_restore_time` varchar(5) DEFAULT NULL,
  `menu_permissions` varchar(500) DEFAULT NULL,
  `remark` varchar(500) DEFAULT NULL,
  `sub_token` varchar(64) DEFAULT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO `user` (`id`, `user`, `pwd`, `role_id`, `exp_time`, `flow`, `in_flow`, `out_flow`, `flow_reset_time`, `num`, `created_time`, `updated_time`, `status`) VALUES
(1, 'admin', '21232f297a57a5a743894a0e4a801fc3', 0, 2727251700000, 99999, 0, 0, 1, 99999, 1748914865000, 1754011744252, 1);

CREATE TABLE `user_group` (
  `id` int(10) NOT NULL,
  `name` varchar(200) DEFAULT NULL,
  `sort` int(10) NOT NULL DEFAULT '0',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `single_tunnel_group` (
  `id` int(10) NOT NULL,
  `name` varchar(200) DEFAULT NULL,
  `owner_user_id` bigint(20) DEFAULT NULL,
  `sort` int(10) NOT NULL DEFAULT '0',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `package_plan` (
  `id` int(10) NOT NULL,
  `name` varchar(200) NOT NULL,
  `description` varchar(1000) DEFAULT NULL,
  `type` varchar(50) NOT NULL DEFAULT 'traffic',
  `group_id` bigint(20) NOT NULL,
  `node_group_ids` text DEFAULT NULL,
  `additional_group_ids` text DEFAULT NULL,
  `traffic` bigint(20) NOT NULL DEFAULT '0',
  `duration_days` int(10) NOT NULL DEFAULT '0',
  `max_rules` int(10) NOT NULL DEFAULT '0',
  `price` decimal(10,2) NOT NULL DEFAULT '0.00',
  `hidden` int(10) NOT NULL DEFAULT '0',
  `sort` int(10) NOT NULL DEFAULT '0',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1',
  `user_speed_limit` int(11) NOT NULL DEFAULT '0',
  `flow_reset_time` bigint(20) NOT NULL DEFAULT '-1',
  `flow_reset_clock` varchar(5) NOT NULL DEFAULT '00:00'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `orders` (
  `id` int(10) NOT NULL,
  `order_no` varchar(64) NOT NULL,
  `user_id` int(10) NOT NULL,
  `user_name` varchar(100) DEFAULT NULL,
  `type` varchar(50) NOT NULL DEFAULT 'package',
  `package_id` bigint(20) DEFAULT NULL,
  `redeem_code` varchar(100) DEFAULT NULL,
  `channel_id` varchar(64) DEFAULT NULL,
  `payment_verification` text DEFAULT NULL,
  `display_name` varchar(200) DEFAULT NULL,
  `trade_no` varchar(64) DEFAULT NULL,
  `info` varchar(500) DEFAULT NULL,
  `amount` decimal(10,2) NOT NULL DEFAULT '0.00',
  `order_status` int(10) NOT NULL DEFAULT '1',
  `pay_amount` decimal(10,2) DEFAULT NULL,
  `pay_type` varchar(20) DEFAULT NULL,
  `paid_time` bigint(20) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `redeem_code` (
  `id` int(10) NOT NULL,
  `code` varchar(100) NOT NULL,
  `type` varchar(20) NOT NULL DEFAULT 'discount',
  `package_id` bigint(20) DEFAULT NULL,
  `discount_ratio` int(10) NOT NULL DEFAULT '100',
  `amount` decimal(10,2) DEFAULT NULL,
  `uses_remaining` int(10) NOT NULL DEFAULT '1',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `invite_telegram_verification` (
  `chat_id` varchar(32) NOT NULL PRIMARY KEY,
  `code_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `expires_at` bigint NOT NULL,
  UNIQUE KEY `unique_invite_telegram_hash` (`code_hash`),
  KEY `idx_invite_telegram_expiry` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `invite_code` (
  `inviter_id` int DEFAULT NULL,
  `id` int(10) NOT NULL,
  `code` varchar(100) NOT NULL,
  `uses_remaining` int(10) NOT NULL DEFAULT '1',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `task_queue` (
  `id` int(10) NOT NULL,
  `task_type` varchar(50) NOT NULL,
  `dedup_key` varchar(100) DEFAULT NULL,
  `payload` text,
  `status` varchar(20) NOT NULL DEFAULT 'PENDING',
  `retry_count` int(10) NOT NULL DEFAULT '0',
  `last_error` varchar(500) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) NOT NULL,
  `completed_time` bigint(20) DEFAULT NULL,
  `next_run_at` bigint(20) GENERATED ALWAYS AS (
    `updated_time` + CASE
      WHEN `retry_count` <= 0 THEN
        CASE WHEN `task_type` = 'FORWARD_SYNC' AND `dedup_key` LIKE 'deployment:%' THEN 60000 ELSE 0 END
      WHEN `retry_count` = 1 THEN 300000
      WHEN `retry_count` = 2 THEN 600000
      WHEN `retry_count` = 3 THEN 1200000
      WHEN `retry_count` = 4 THEN 2400000
      ELSE 3600000
    END
  ) STORED
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `task_queue_node` (
  `id` int(10) NOT NULL,
  `task_queue_id` bigint(20) NOT NULL,
  `node_id` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `telegram_send_log` (
  `id` int(10) NOT NULL,
  `user_id` bigint(20) DEFAULT NULL,
  `chat_id` varchar(64) NOT NULL,
  `type` varchar(50) NOT NULL,
  `content` text,
  `status` varchar(20) NOT NULL,
  `error` varchar(500) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `task_error_log` (
  `id` int(10) NOT NULL,
  `task_type` varchar(50) NOT NULL,
  `error` varchar(500) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `user_tunnel` (
  `id` int(10) NOT NULL,
  `user_id` int(10) NOT NULL,
  `tunnel_id` int(10) NOT NULL,
  `speed_id` int(10) DEFAULT NULL,
  `num` int(10) DEFAULT NULL,
  `flow` bigint(20) DEFAULT NULL,
  `in_flow` bigint(20) NOT NULL DEFAULT '0',
  `out_flow` bigint(20) NOT NULL DEFAULT '0',
  `flow_reset_time` bigint(20) DEFAULT NULL,
  `last_flow_reset_at` bigint(20) NOT NULL DEFAULT 0,
  `exp_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE `config` (
  `id` int(10) NOT NULL,
  `name` varchar(200) NOT NULL,
  `value` longtext NOT NULL,
  `time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO `config` (`id`, `name`, `value`, `time`) VALUES
(1, 'app_name', 'flux', 1755147963000);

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

ALTER TABLE `forward`
  ADD PRIMARY KEY (`id`);

ALTER TABLE `device_group`
  ADD PRIMARY KEY (`id`);

ALTER TABLE `device_group_chain_hop`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_device_group_id` (`device_group_id`);

ALTER TABLE `device_group_user_group_relation`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_device_group_user_group_relation_group` (`device_group_id`),
  ADD KEY `idx_device_group_user_group_relation_user_group` (`user_group_id`);

ALTER TABLE `user_daily_raw_flow`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `uniq_user_day` (`user_id`,`day`);

ALTER TABLE `node_daily_raw_flow`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `uniq_node_day` (`node_id`,`day`);

ALTER TABLE `node_traffic_cycle`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `uniq_node` (`node_id`);

ALTER TABLE `node`
  ADD PRIMARY KEY (`id`);

ALTER TABLE `speed_limit`
  ADD PRIMARY KEY (`id`);

ALTER TABLE `statistics_flow`
  ADD PRIMARY KEY (`id`);

ALTER TABLE `tunnel`
  ADD PRIMARY KEY (`id`);

ALTER TABLE `user`
  ADD KEY `idx_user_inviter` (`inviter_id`),
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `uk_user_login` (`user`),
  ADD UNIQUE KEY `uk_user_sub_token` (`sub_token`);

ALTER TABLE `user_tunnel`
  ADD PRIMARY KEY (`id`);

ALTER TABLE `config`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `name` (`name`);

ALTER TABLE `user_group`
  ADD PRIMARY KEY (`id`);

ALTER TABLE `single_tunnel_group`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_single_tunnel_group_owner` (`owner_user_id`);

ALTER TABLE `package_plan`
  ADD PRIMARY KEY (`id`);

ALTER TABLE `forward_group`
  ADD PRIMARY KEY (`id`);

ALTER TABLE `orders`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_order_commission_retry` (`type`,`order_status`,`id`),
  ADD UNIQUE KEY `unique_order_no` (`order_no`),
  ADD KEY `idx_orders_user_type_id` (`user_id`,`type`,`id`),
  ADD KEY `idx_orders_type_trade_no` (`type`,`trade_no`);

ALTER TABLE `redeem_code`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `unique_redeem_code` (`code`);

ALTER TABLE `invite_code`
  ADD KEY `idx_invite_code_inviter` (`inviter_id`),
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `unique_invite_code` (`code`);

ALTER TABLE `task_queue`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `unique_task_queue_type_dedup` (`task_type`,`dedup_key`),
  ADD KEY `idx_task_queue_status` (`status`,`completed_time`),
  ADD KEY `idx_task_queue_status_retry_count` (`status`,`retry_count`),
  ADD KEY `idx_task_queue_status_next_run` (`status`,`next_run_at`);

ALTER TABLE `telegram_send_log`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_telegram_send_log_created` (`created_time`),
  ADD KEY `idx_telegram_send_log_type_status` (`type`,`status`);

ALTER TABLE `task_error_log`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_task_error_log_created` (`created_time`);

ALTER TABLE `task_queue_node`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_task_queue_node_task` (`task_queue_id`),
  ADD KEY `idx_task_queue_node_node` (`node_id`);

ALTER TABLE `forward`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `device_group`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `device_group_chain_hop`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `device_group_user_group_relation`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `user_daily_raw_flow`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `node_daily_raw_flow`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `node_traffic_cycle`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `node`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `speed_limit`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `statistics_flow`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `tunnel`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `user`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `user_tunnel`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `config`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `user_group`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `single_tunnel_group`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `package_plan`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `forward_group`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `orders`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `redeem_code`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `invite_code`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `task_queue`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `task_queue_node`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `task_error_log`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

ALTER TABLE `telegram_send_log`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;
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

COMMIT;

SET CHARACTER_SET_CLIENT=@OLD_CHARACTER_SET_CLIENT;
SET CHARACTER_SET_RESULTS=@OLD_CHARACTER_SET_RESULTS;
SET COLLATION_CONNECTION=@OLD_COLLATION_CONNECTION;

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

CREATE TABLE IF NOT EXISTS `flow_stream_cursor` (
    `stream_id` char(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `last_sequence` bigint(20) NOT NULL,
    PRIMARY KEY (`stream_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `hourly_billed_flow` (
    `user_id` int(10) NOT NULL,
    `bucket_start` bigint(20) NOT NULL,
    `time` varchar(5) NOT NULL,
    `flow` bigint(20) NOT NULL,
    `total_flow` bigint(20) NOT NULL,
    PRIMARY KEY (`user_id`, `bucket_start`),
    KEY `idx_hourly_flow_bucket` (`bucket_start`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `flow_billing_history` (
    `source_type` varchar(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `source_id` bigint(20) NOT NULL,
    `effective_at` bigint(20) NOT NULL,
    `single_direction` tinyint(1) NOT NULL,
    `multiplier` decimal(16,6) NOT NULL,
    PRIMARY KEY (`source_type`, `source_id`, `effective_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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
