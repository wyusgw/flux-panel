-- phpMyAdmin SQL Dump
-- version 5.2.0
-- https://www.phpmyadmin.net/
--
-- 主机： localhost
-- 生成日期： 2025-08-14 21:52:52
-- 服务器版本： 5.7.40-log
-- PHP 版本： 7.4.33

SET SQL_MODE = "NO_AUTO_VALUE_ON_ZERO";
START TRANSACTION;
SET time_zone = "+00:00";


/*!40101 SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT */;
/*!40101 SET @OLD_CHARACTER_SET_RESULTS=@@CHARACTER_SET_RESULTS */;
/*!40101 SET @OLD_COLLATION_CONNECTION=@@COLLATION_CONNECTION */;
/*!40101 SET NAMES utf8mb4 */;

--
-- 数据库： `gost`
--

-- --------------------------------------------------------

--
-- 表的结构 `forward`
--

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
  `backup_out_node_ids` varchar(100) DEFAULT NULL COMMENT '故障转移：实际部署的备用出口节点ID，英文逗号分隔，按优先级',
  `chain_hops` varchar(1000) DEFAULT NULL COMMENT '链式出口：实际部署的路径（JSON，每一跳的节点、设备组、端口、协议）',
  `exit_protocol` varchar(20) DEFAULT NULL COMMENT '普通出口实际部署的传输协议',
  `device_config_synced` tinyint(1) NOT NULL DEFAULT 1 COMMENT '设备组规则已按当前配置格式同步',
  `speed_limit` int(11) NOT NULL DEFAULT '0'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `device_group`
--

CREATE TABLE `device_group` (
  `id` int(10) NOT NULL,
  `name` varchar(200) NOT NULL,
  `node_id` bigint(20) DEFAULT NULL COMMENT '链式出口设备组（direction=chain）没有自己的物理节点，此字段为空',
  `direction` varchar(20) NOT NULL DEFAULT 'inbound',
  `protocol` varchar(20) NOT NULL DEFAULT 'tls' COMMENT '出口协议类型（TLS/WSS/TCP/MTLS/MWSS/MTCP），仅出口/入口＋出口设备组用到',
  `owner_user_id` bigint(20) DEFAULT NULL COMMENT '单端隧道用户自建设备组的拥有者用户ID；管理员建立的设备组此字段为空',
  `single_tunnel_group_id` int(10) DEFAULT NULL COMMENT '单端隧道设备所属的单端组ID（用户自建设备时选择），管理员建立的设备组此字段为空',
  `shared` tinyint(1) NOT NULL DEFAULT '0' COMMENT '已弃用：共享功能已移除，自建设备组只有拥有者可用',
  `ratio` decimal(10,2) NOT NULL DEFAULT '1.00',
  `hide_in_probe` int(10) NOT NULL DEFAULT '0',
  `remark` varchar(500) DEFAULT NULL,
  `config` longtext COMMENT '高级编辑保存的 JSON 配置',
  `allowed_out_group_ids` varchar(500) DEFAULT NULL COMMENT '限制出口：允许使用的出口设备组ID，英文逗号分隔，为空不限制',
  `direct_forward_mode` tinyint(1) NOT NULL DEFAULT '1' COMMENT '直接转发策略：0-禁止，1-可选，2-强制',
  `udp_source_in_out` tinyint(1) NOT NULL DEFAULT '0' COMMENT 'UDP源进源出：1-入口UDP监听每个网卡的IP',
  `failover_group_id` bigint(20) DEFAULT NULL COMMENT '故障转移组：备用出口设备组ID，为空表示无',
  `allowed_in_group_ids` varchar(500) DEFAULT NULL COMMENT '限制入口：允许使用的入口设备组ID，英文逗号分隔，为空不限制',
  `sort` int(10) NOT NULL DEFAULT '0',
  `offline_grace_enabled` tinyint(1) DEFAULT NULL,
  `offline_grace_seconds` int(10) DEFAULT NULL,
  `offline_retain_enabled` tinyint(1) DEFAULT NULL,
  `offline_retain_seconds` int(10) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `device_group_chain_hop`：链式出口设备组（direction='chain'）的多跳配置，
-- 每一跳复用一个已存在的出口（direction='outbound'）设备组作为中继节点
--

CREATE TABLE `device_group_chain_hop` (
  `id` int(10) NOT NULL,
  `device_group_id` bigint(20) NOT NULL,
  `hop_order` int(10) NOT NULL,
  `target_device_group_id` bigint(20) NOT NULL,
  `mux` tinyint(1) NOT NULL DEFAULT '0',
  `created_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `device_group_user_group_relation`
-- 设备组与用户组的多对多关联：一个设备组可以同时对多个用户组可见
--

CREATE TABLE `device_group_user_group_relation` (
  `id` int(10) NOT NULL,
  `device_group_id` bigint(20) NOT NULL,
  `user_group_id` bigint(20) NOT NULL,
  `created_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `user_daily_raw_flow`：用户按自然日累计的原始流量（不计设备组流量倍率），
-- 供"我的转发规则"页「统计数据」弹窗的今日/昨日流量展示使用
--

CREATE TABLE `user_daily_raw_flow` (
  `id` int(10) NOT NULL,
  `user_id` int(10) NOT NULL,
  `day` varchar(10) NOT NULL,
  `raw_bytes` bigint(20) NOT NULL DEFAULT '0',
  `updated_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `node_daily_raw_flow`：节点按自然日累计的原始流量（不计流量倍率），
-- 供管理员仪表盘「今日/昨日节点流量排行」展示使用
--

CREATE TABLE `node_daily_raw_flow` (
  `id` int(10) NOT NULL,
  `node_id` bigint(20) NOT NULL,
  `day` varchar(10) NOT NULL,
  `raw_bytes` bigint(20) NOT NULL DEFAULT '0',
  `updated_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `node_online_history`：节点在线数量的定时采样记录（每 5 分钟一条，默认保留 31 天），
-- 供管理员仪表盘「节点在线」曲线图使用
--

CREATE TABLE `node_online_history` (
  `id` int(10) NOT NULL,
  `sample_time` bigint(20) NOT NULL,
  `online_count` int(10) NOT NULL DEFAULT '0',
  `total_count` int(10) NOT NULL DEFAULT '0'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `node_traffic_cycle`：节点状态页的周期流量（默认每月 1 日重置，重置日可在站点设置 node_traffic_reset_day 调整），
-- 由节点上报的网卡累计流量按差值累加得到，服务器重启导致网卡计数器归零时也不会丢失已累计的部分
--

CREATE TABLE `node_traffic_cycle` (
  `id` int(10) NOT NULL,
  `node_id` bigint(20) NOT NULL,
  `cycle_start` bigint(20) NOT NULL,
  `up_bytes` bigint(20) NOT NULL DEFAULT '0',
  `down_bytes` bigint(20) NOT NULL DEFAULT '0',
  `last_raw_up` bigint(20) NOT NULL DEFAULT '0',
  `last_raw_down` bigint(20) NOT NULL DEFAULT '0',
  `last_boot_time` bigint(20) DEFAULT NULL COMMENT '节点上次上报的开机时间（Unix 秒），用于区分服务器重启和统计范围变化',
  `updated_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `forward_group`
--

CREATE TABLE `forward_group` (
  `id` int(10) NOT NULL,
  `user_id` int(10) DEFAULT NULL,
  `name` varchar(200) NOT NULL,
  `sort` int(10) NOT NULL DEFAULT '0',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `node`
--

CREATE TABLE `node` (
  `id` int(10) NOT NULL,
  `name` varchar(100) NOT NULL,
  `secret` varchar(100) NOT NULL,
  `ip` longtext,
  `server_ip` varchar(100) NOT NULL,
  `port_sta` int(10) NOT NULL,
  `port_end` int(10) NOT NULL,
  `version` varchar(100) DEFAULT NULL,
  `http` int(10) NOT NULL DEFAULT '0',
  `tls` int(10) NOT NULL DEFAULT '0',
  `socks` int(10) NOT NULL DEFAULT '0',
  `ss` int(10) NOT NULL DEFAULT '0',
  `proxy` varchar(500) DEFAULT NULL,
  `settings_revision` bigint(20) NOT NULL DEFAULT 0,
  `last_info` text DEFAULT NULL COMMENT '离线前最后一次上报的状态（JSON）',
  `offline_time` bigint(20) DEFAULT NULL COMMENT '最近一次被标记为离线的时间（毫秒）',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `node_group`
-- 节点组：对节点进行分类，用于分配哪些节点可被套餐/用户组使用
--

CREATE TABLE `node_group` (
  `id` int(10) NOT NULL,
  `name` varchar(200) DEFAULT NULL,
  `sort` int(10) NOT NULL DEFAULT '0',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `node_group_relation`
-- 节点与节点组的多对多关联，一个节点可以同时属于多个节点组
--

CREATE TABLE `node_group_relation` (
  `id` int(10) NOT NULL,
  `node_group_id` bigint(20) NOT NULL,
  `node_id` bigint(20) NOT NULL,
  `created_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `speed_limit`
--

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

-- --------------------------------------------------------

--
-- 表的结构 `statistics_flow`
--

CREATE TABLE `statistics_flow` (
  `id` int(10) NOT NULL,
  `user_id` int(10) NOT NULL,
  `flow` bigint(20) NOT NULL,
  `total_flow` bigint(20) NOT NULL,
  `time` varchar(100) NOT NULL,
  `created_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `tunnel`
--

CREATE TABLE `tunnel` (
  `id` int(10) NOT NULL,
  `name` varchar(100) NOT NULL,
  `traffic_ratio` decimal(10,1) NOT NULL DEFAULT '1.0',
  `in_node_id` int(10) NOT NULL,
  `in_ip` longtext NOT NULL,
  `out_node_id` int(10) NOT NULL,
  `out_ip` varchar(100) NOT NULL,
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

-- --------------------------------------------------------

--
-- 表的结构 `user`
--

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
  `disable_reason` int(10) NOT NULL DEFAULT '0' COMMENT '停用原因：0-未停用，1-管理员禁用，2-账号到期',
  `group_id` bigint(20) DEFAULT NULL,
  `package_id` bigint(20) DEFAULT NULL,
  `wallet_balance` decimal(20,2) NOT NULL DEFAULT '0.00',
  `auto_renew` int(10) NOT NULL DEFAULT '0',
  `telegram_chat_id` varchar(64) DEFAULT NULL,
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
  `sub_token` varchar(64) DEFAULT NULL COMMENT '订阅流量查询地址用的 Token，可在个人中心重置'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

--
-- 转存表中的数据 `user`
--

INSERT INTO `user` (`id`, `user`, `pwd`, `role_id`, `exp_time`, `flow`, `in_flow`, `out_flow`, `flow_reset_time`, `num`, `created_time`, `updated_time`, `status`) VALUES
(1, 'admin', '21232f297a57a5a743894a0e4a801fc3', 0, 2727251700000, 99999, 0, 0, 1, 99999, 1748914865000, 1754011744252, 1);

-- --------------------------------------------------------

--
-- 表的结构 `user_group`
--

CREATE TABLE `user_group` (
  `id` int(10) NOT NULL,
  `name` varchar(200) DEFAULT NULL,
  `sort` int(10) NOT NULL DEFAULT '0',
  `node_group_ids` varchar(500) DEFAULT NULL COMMENT '可用节点组：英文逗号分隔的节点组ID，空表示不限制',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `single_tunnel_group`
-- 单端组：普通用户自己建立、用来给自己的单端隧道设备分组分类，每个用户只能看到/管理自己建立的单端组
--

CREATE TABLE `single_tunnel_group` (
  `id` int(10) NOT NULL,
  `name` varchar(200) DEFAULT NULL,
  `owner_user_id` bigint(20) DEFAULT NULL COMMENT '拥有者用户ID，该单端组只属于这个用户',
  `sort` int(10) NOT NULL DEFAULT '0',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `package_plan`
--

CREATE TABLE `package_plan` (
  `id` int(10) NOT NULL,
  `name` varchar(200) NOT NULL,
  `description` varchar(1000) DEFAULT NULL,
  `type` varchar(50) NOT NULL DEFAULT 'traffic',
  `group_id` bigint(20) NOT NULL,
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

-- --------------------------------------------------------

--
-- 表的结构 `orders`
--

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

-- --------------------------------------------------------

--
-- 表的结构 `redeem_code`
--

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

-- --------------------------------------------------------

--
-- 表的结构 `invite_code`
--

CREATE TABLE `invite_code` (
  `id` int(10) NOT NULL,
  `code` varchar(100) NOT NULL,
  `uses_remaining` int(10) NOT NULL DEFAULT '1',
  `created_time` bigint(20) NOT NULL,
  `updated_time` bigint(20) DEFAULT NULL,
  `status` int(10) NOT NULL DEFAULT '1'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `task_queue`
-- 通用异步任务重试队列：任务（如转发同步、Telegram 通知发送）失败时登记在这里，
-- 由对应的 TaskHandler 重试；重试成功后状态转为 SUCCESS 并保留 24 小时供查看（由定时任务清理），
-- 仍失败则累加 retry_count 并记录 last_error，状态保持 PENDING，等待下一次触发（节点上线、定时兜底扫描）再试。
-- payload 为任务自描述的 JSON，dedup_key 配合 task_type 去重（同一任务类型+key 只保留一条记录）
--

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

-- --------------------------------------------------------

--
-- 表的结构 `task_queue_node`
-- task_queue 记录与节点的关联表：节点重新上线时，据此找出所有与该节点相关、待重试的任务
--

CREATE TABLE `task_queue_node` (
  `id` int(10) NOT NULL,
  `task_queue_id` bigint(20) NOT NULL,
  `node_id` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `telegram_send_log`
-- Telegram 通知发送记录：每次尝试发送（无论成功/失败）都登记一条，供管理员查看送达状态；
-- 与 task_queue 的 TELEGRAM_NOTIFY 类型不同，后者只登记失败后待重试的任务，这里覆盖全部发送历史
--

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

-- --------------------------------------------------------

--
-- 表的结构 `task_error_log`
-- 任务队列报错日志：任务首次登记进队列以及每次重试失败时各记一条，供队列监控页统计报错数量，默认超过 7 天由定时任务清理，可在站点设置中修改
--

CREATE TABLE `task_error_log` (
  `id` int(10) NOT NULL,
  `task_type` varchar(50) NOT NULL,
  `error` varchar(500) DEFAULT NULL,
  `created_time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- --------------------------------------------------------

--
-- 表的结构 `user_tunnel`
--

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

-- --------------------------------------------------------

--
-- 表的结构 `config`
--

CREATE TABLE `config` (
  `id` int(10) NOT NULL,
  `name` varchar(200) NOT NULL,
  `value` longtext NOT NULL,
  `time` bigint(20) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

--
-- 转存表中的数据 `config`
--

INSERT INTO `config` (`id`, `name`, `value`, `time`) VALUES
(1, 'app_name', 'flux', 1755147963000);

--
-- 表的结构 `demo_change_log`：演示账号的改动记录，用于定时恢复
--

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

--
-- 转储表的索引
--

--
-- 表的索引 `forward`
--
ALTER TABLE `forward`
  ADD PRIMARY KEY (`id`);

--
-- 表的索引 `device_group`
--
ALTER TABLE `device_group`
  ADD PRIMARY KEY (`id`);

--
-- 表的索引 `device_group_chain_hop`
--
ALTER TABLE `device_group_chain_hop`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_device_group_id` (`device_group_id`);

--
-- 表的索引 `device_group_user_group_relation`
--
ALTER TABLE `device_group_user_group_relation`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_device_group_user_group_relation_group` (`device_group_id`),
  ADD KEY `idx_device_group_user_group_relation_user_group` (`user_group_id`);

--
-- 表的索引 `user_daily_raw_flow`
--
ALTER TABLE `user_daily_raw_flow`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `uniq_user_day` (`user_id`,`day`);

--
-- 表的索引 `node_daily_raw_flow`
--
ALTER TABLE `node_daily_raw_flow`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `uniq_node_day` (`node_id`,`day`);

--
-- 表的索引 `node_online_history`
--
ALTER TABLE `node_online_history`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_sample_time` (`sample_time`);

--
-- 表的索引 `node_traffic_cycle`
--
ALTER TABLE `node_traffic_cycle`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `uniq_node` (`node_id`);

--
-- 表的索引 `node`
--
ALTER TABLE `node`
  ADD PRIMARY KEY (`id`);

--
-- 表的索引 `node_group`
--
ALTER TABLE `node_group`
  ADD PRIMARY KEY (`id`);

--
-- 表的索引 `node_group_relation`
--
ALTER TABLE `node_group_relation`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_node_group_relation_group` (`node_group_id`),
  ADD KEY `idx_node_group_relation_node` (`node_id`);

--
-- 表的索引 `speed_limit`
--
ALTER TABLE `speed_limit`
  ADD PRIMARY KEY (`id`);

--
-- 表的索引 `statistics_flow`
--
ALTER TABLE `statistics_flow`
  ADD PRIMARY KEY (`id`);

--
-- 表的索引 `tunnel`
--
ALTER TABLE `tunnel`
  ADD PRIMARY KEY (`id`);

--
-- 表的索引 `user`
--
ALTER TABLE `user`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `uk_user_login` (`user`),
  ADD UNIQUE KEY `uk_user_sub_token` (`sub_token`);

--
-- 表的索引 `user_tunnel`
--
ALTER TABLE `user_tunnel`
  ADD PRIMARY KEY (`id`);

--
-- 表的索引 `config`
--
ALTER TABLE `config`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `name` (`name`);

--
-- 表的索引 `user_group`
--
ALTER TABLE `user_group`
  ADD PRIMARY KEY (`id`);

--
-- 表的索引 `single_tunnel_group`
--
ALTER TABLE `single_tunnel_group`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_single_tunnel_group_owner` (`owner_user_id`);

--
-- 表的索引 `package_plan`
--
ALTER TABLE `package_plan`
  ADD PRIMARY KEY (`id`);

--
-- 表的索引 `forward_group`
--
ALTER TABLE `forward_group`
  ADD PRIMARY KEY (`id`);

--
-- 表的索引 `orders`
--
ALTER TABLE `orders`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `unique_order_no` (`order_no`),
  ADD KEY `idx_orders_user_type_id` (`user_id`,`type`,`id`),
  ADD KEY `idx_orders_type_trade_no` (`type`,`trade_no`);

--
-- 表的索引 `redeem_code`
--
ALTER TABLE `redeem_code`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `unique_redeem_code` (`code`);

--
-- 表的索引 `invite_code`
--
ALTER TABLE `invite_code`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `unique_invite_code` (`code`);

--
-- 表的索引 `task_queue`
--
ALTER TABLE `task_queue`
  ADD PRIMARY KEY (`id`),
  ADD UNIQUE KEY `unique_task_queue_type_dedup` (`task_type`,`dedup_key`),
  ADD KEY `idx_task_queue_status` (`status`,`completed_time`),
  ADD KEY `idx_task_queue_status_retry_count` (`status`,`retry_count`),
  ADD KEY `idx_task_queue_status_next_run` (`status`,`next_run_at`);

--
-- 表的索引 `telegram_send_log`
--
ALTER TABLE `telegram_send_log`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_telegram_send_log_created` (`created_time`),
  ADD KEY `idx_telegram_send_log_type_status` (`type`,`status`);

--
-- 表的索引 `task_error_log`
--
ALTER TABLE `task_error_log`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_task_error_log_created` (`created_time`);

--
-- 表的索引 `task_queue_node`
--
ALTER TABLE `task_queue_node`
  ADD PRIMARY KEY (`id`),
  ADD KEY `idx_task_queue_node_task` (`task_queue_id`),
  ADD KEY `idx_task_queue_node_node` (`node_id`);

--
-- 在导出的表使用AUTO_INCREMENT
--

--
-- 使用表AUTO_INCREMENT `forward`
--
ALTER TABLE `forward`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `device_group`
--
ALTER TABLE `device_group`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `device_group_chain_hop`
--
ALTER TABLE `device_group_chain_hop`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `device_group_user_group_relation`
--
ALTER TABLE `device_group_user_group_relation`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `user_daily_raw_flow`
--
ALTER TABLE `user_daily_raw_flow`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `node_daily_raw_flow`
--
ALTER TABLE `node_daily_raw_flow`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `node_online_history`
--
ALTER TABLE `node_online_history`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `node_traffic_cycle`
--
ALTER TABLE `node_traffic_cycle`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `node`
--
ALTER TABLE `node`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `node_group`
--
ALTER TABLE `node_group`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `node_group_relation`
--
ALTER TABLE `node_group_relation`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `speed_limit`
--
ALTER TABLE `speed_limit`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `statistics_flow`
--
ALTER TABLE `statistics_flow`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `tunnel`
--
ALTER TABLE `tunnel`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `user`
--
ALTER TABLE `user`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `user_tunnel`
--
ALTER TABLE `user_tunnel`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `config`
--
ALTER TABLE `config`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `user_group`
--
ALTER TABLE `user_group`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `single_tunnel_group`
--
ALTER TABLE `single_tunnel_group`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `package_plan`
--
ALTER TABLE `package_plan`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `forward_group`
--
ALTER TABLE `forward_group`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `orders`
--
ALTER TABLE `orders`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `redeem_code`
--
ALTER TABLE `redeem_code`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `invite_code`
--
ALTER TABLE `invite_code`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `task_queue`
--
ALTER TABLE `task_queue`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `task_queue_node`
--
ALTER TABLE `task_queue_node`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `task_error_log`
--
ALTER TABLE `task_error_log`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;

--
-- 使用表AUTO_INCREMENT `telegram_send_log`
--
ALTER TABLE `telegram_send_log`
  MODIFY `id` int(10) NOT NULL AUTO_INCREMENT, AUTO_INCREMENT=1;
COMMIT;

/*!40101 SET CHARACTER_SET_CLIENT=@OLD_CHARACTER_SET_CLIENT */;
/*!40101 SET CHARACTER_SET_RESULTS=@OLD_CHARACTER_SET_RESULTS */;
/*!40101 SET COLLATION_CONNECTION=@OLD_COLLATION_CONNECTION */;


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
