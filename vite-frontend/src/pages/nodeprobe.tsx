import { groupLabel, hasGroupName, type GroupLabelSource } from "@/utils/group-label";
import { locale, tr } from "../i18n/index.ts";
import { useFixedTitle } from "@/hooks/use-fixed-title";
import { memo, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { useNavigate } from 'react-router-dom';
import { Button } from '@heroui/button';
import axios from 'axios';
import { getProbeDeviceGroups, getProbeNodes, getProbeNodeGroups, getNodeRegions, getUserGroupNames } from '@/api';
import { LanguageSwitch } from '@/components/language-switch';
import { StyleThemeToggle } from '@/components/style-theme';
import { ProbeDialog, ProbeIcon, ProbeSettings } from '@/components/probe-settings';
import { clearProbePreferences, defaults, isExitIp, orderMembers, probeKey, probeTitle, readProbePreferences, type ProbePreferences } from '@/utils/probe-preferences';
import { JwtUtil } from '@/utils/jwt';
import toast from 'react-hot-toast';
import '@/styles/probe.css';
import { OsLogo } from '@/components/os-logo';
import { EmptyState } from "@/components/empty-state";
import { isAdmin } from '@/utils/auth';
import { canAccessPath, useMenuPermissions } from '@/utils/menu-permissions';
import 'flag-icons/css/flag-icons.min.css';

const connectionToastId = 'probe-connection';

function notifyProbe(message: string, id = 'probe-preferences') {
  toast.custom(({ visible, ariaProps }) => (
    <div className="probe-toast" data-visible={visible} {...ariaProps}>
      <div className="probe-toast-surface">{message}</div>
    </div>
  ), { id, position: 'bottom-center', removeDelay: 380 });
}

const UploadIcon = ({ className = 'w-4 h-4' }: { className?: string }) => (
  <svg className={className} fill="none" stroke="currentColor" strokeWidth={2} viewBox="0 0 20 20">
    <path strokeLinecap="round" strokeLinejoin="round" d="M10 16V4M5 9l5-5 5 5" />
  </svg>
);
const DownloadIcon = ({ className = 'w-4 h-4' }: { className?: string }) => (
  <svg className={className} fill="none" stroke="currentColor" strokeWidth={2} viewBox="0 0 20 20">
    <path strokeLinecap="round" strokeLinejoin="round" d="M10 4v12M5 11l5 5 5-5" />
  </svg>
);

type Node = {
  id: number; name: string; status?: number; portSta?: number; portEnd?: number; portRanges?: string;
  liveVersion?: string;
  connectionStatus?: 'online' | 'offline';
  /** 设备离线保留期：离线前最后一次上报的状态（节点列表里离线且在保留期内才有） */
  retainedInfo?: string | null;
  /** 最后状态保留到什么时候（毫秒），过了就清空；为空表示不在保留期 */
  retainedUntil?: number | null;
  systemInfo?: {
    cpuUsage: number; cpuModel?: string;
    osName?: string; osVersion?: string; kernelVersion?: string; arch?: string; virtualization?: string;
    memoryUsage: number; memoryTotal?: number; memoryUsed?: number; memoryAvailable?: number;
    storageUsage: number; storageTotal?: number; storageUsed?: number; storageFree?: number;
    /** 新版节点读取网卡计数的时间（Unix 毫秒），用来算两次上报的间隔 */
    sampledAtMs?: number;
    bootTime?: number;
    uploadTraffic?: number; downloadTraffic?: number; cycleUpload?: number; cycleDownload?: number; cycleStart?: number; uploadSpeed?: number; downloadSpeed?: number;
    inboundTcpConnections?: number; outboundTcpConnections?: number;
    inboundUdpConnections?: number; outboundUdpConnections?: number;
    uptime: number;
  } | null;
};
type DeviceGroup = { direction?: string; nodeId: number; userGroupIds?: number[]; ownerUserId?: number | null; ratio?: number; remark?: string; hideInProbe?: number };

/**
 * 节点上报的状态 → 页面显示用的数据。prev 是上一次的数据，用来按两次上报的流量差算速度；
 * 没有可比较的采样（刚打开页面、节点重启、离线保留的最后状态）时不显示速度。
 */
const trafficValue = (value: unknown): number | undefined => {
  if (typeof value !== 'number' && (typeof value !== 'string' || !value.trim())) return undefined;
  const count = Number(value);
  return Number.isFinite(count) && count >= 0 ? count : undefined;
};

const toSystemInfo = (info: any, prev: Node['systemInfo'] | null | undefined): NonNullable<Node['systemInfo']> => {
  const uptime = Number(info.uptime) || 0;
  const upload = trafficValue(info.bytes_transmitted), download = trafficValue(info.bytes_received);
  const sampledAtMs = Number(info.sampled_at_ms) || undefined;
  const bootTime = Number(info.boot_time) || undefined;
  // 间隔优先按节点读取网卡计数的毫秒时间算；开机时长只精确到秒，按它算偶尔会差一秒，速度翻倍或少三分之一。
  // 旧版节点没有这个时间，或时间异常（节点时钟被调整、两次上报相隔太久）时退回按开机时长算
  const preciseElapsed = sampledAtMs && prev?.sampledAtMs ? (sampledAtMs - prev.sampledAtMs) / 1000 : undefined;
  const elapsed = preciseElapsed !== undefined && preciseElapsed > 0 && preciseElapsed <= 60 ? preciseElapsed : uptime - (prev?.uptime ?? uptime);
  const rebooted = prev && (uptime < prev.uptime || (bootTime && prev.bootTime && Math.abs(bootTime - prev.bootTime) > 30));
  const speed = (current?: number, previous?: number) =>
    !rebooted && elapsed > 0 && elapsed <= 60 && current !== undefined && previous !== undefined && current >= previous
      ? (current - previous) / elapsed : undefined;
  return {
    cpuUsage: Number(info.cpu_usage) || 0, cpuModel: info.cpu_model || undefined,
    osName: info.os_name || undefined, osVersion: info.os_version || undefined, kernelVersion: info.kernel_version || undefined, arch: info.arch || undefined, virtualization: info.virtualization || undefined,
    memoryUsage: Number(info.memory_usage) || 0, memoryTotal: Number(info.memory_total) || undefined, memoryUsed: Number(info.memory_used) || undefined, memoryAvailable: Number(info.memory_available) || undefined,
    storageUsage: Number(info.storage_usage) || 0, storageTotal: Number(info.storage_total) || undefined, storageUsed: Number(info.storage_used) || undefined, storageFree: Number(info.storage_free) || undefined,
    sampledAtMs, bootTime,
    uploadTraffic: upload, downloadTraffic: download,
    cycleUpload: trafficValue(info.cycle_upload),
    cycleDownload: trafficValue(info.cycle_download),
    cycleStart: trafficValue(info.cycle_start),
    uploadSpeed: speed(upload, prev?.uploadTraffic),
    downloadSpeed: speed(download, prev?.downloadTraffic),
    inboundTcpConnections: info.inbound_tcp_connections !== undefined ? Number(info.inbound_tcp_connections) : undefined,
    outboundTcpConnections: info.outbound_tcp_connections !== undefined ? Number(info.outbound_tcp_connections) : undefined,
    inboundUdpConnections: info.inbound_udp_connections !== undefined ? Number(info.inbound_udp_connections) : undefined,
    outboundUdpConnections: info.outbound_udp_connections !== undefined ? Number(info.outbound_udp_connections) : undefined,
    uptime
  };
};

const formatRetainedUntil = (value: number) => {
  const d = new Date(value);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
};

const formatBytes = (value = 0) => {
  const units = ['KB', 'MB', 'GB', 'TB'];
  let scaled = value / 1024;
  let unit = 0;
  while (scaled >= 1024 && unit < units.length - 1) {
    scaled /= 1024;
    unit++;
  }
  return `${scaled.toFixed(2)} ${units[unit]}`;
};
const formatSpeed = (value?: number) => value === undefined ? '' : `${formatBytes(value)}/s`;
const formatTraffic = (value?: number) => value === undefined ? '' : formatBytes(value);
const formatUptime = (value = 0) => {
  if (value >= 86400) return tr("{0} 天", Math.floor(value / 86400));
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${pad(Math.floor(value / 3600))}:${pad(Math.floor(value % 3600 / 60))}:${pad(Math.floor(value % 60))}`;
};
const meterTone = (value?: number) => value === undefined ? 'idle' : value >= 80 ? 'danger' : value >= 50 ? 'warning' : 'safe';
// 系统标识：agent 上报的是发行版 ID（ubuntu、debian、rhel…）或 GOOS（windows、darwin），这里转成常见的展示名
const OS_DISPLAY_NAMES: Record<string, string> = {
  ubuntu: 'Ubuntu', debian: 'Debian', centos: 'CentOS', rhel: 'RHEL', redhat: 'RHEL', rocky: 'Rocky Linux', almalinux: 'AlmaLinux',
  fedora: 'Fedora', alpine: 'Alpine', arch: 'Arch Linux', manjaro: 'Manjaro', amzn: 'Amazon Linux', ol: 'Oracle Linux', kali: 'Kali Linux',
  opensuse: 'openSUSE', 'opensuse-leap': 'openSUSE', 'opensuse-tumbleweed': 'openSUSE', sles: 'SUSE', gentoo: 'Gentoo', alpinelinux: 'Alpine',
  windows: 'Windows', darwin: 'macOS', freebsd: 'FreeBSD', openbsd: 'OpenBSD', linux: 'Linux',
  linuxmint: 'Linux Mint', raspbian: 'Raspberry Pi OS', deepin: 'Deepin', uos: 'UOS', kylin: 'Kylin',
  openeuler: 'openEuler', euleros: 'EulerOS', anolis: 'Anolis OS', alinux: 'Alibaba Cloud Linux', opencloudos: 'OpenCloudOS', tencentos: 'TencentOS',
  nixos: 'NixOS', openwrt: 'OpenWrt', devuan: 'Devuan', pop: 'Pop!_OS', elementary: 'elementary OS', zorin: 'Zorin OS',
  cloudlinux: 'CloudLinux', scientific: 'Scientific Linux',
  // 旧版节点程序上报的标识（升级节点后改为 os-release 的 amzn / ol / sles 等）
  amazon: 'Amazon Linux', oracle: 'Oracle Linux', suse: 'SUSE'
};
const osDisplayName = (name?: string) => name ? (OS_DISPLAY_NAMES[name.toLowerCase()] || name.charAt(0).toUpperCase() + name.slice(1)) : '';
const RegionCell = ({ code }: { code?: string }) => code ? <span className={`fi fi-${code} fis probe-flag`} /> : null;

// 可点击/悬停查看详情的一行 popover 内容
const PopRow = ({ children }: { children: React.ReactNode }) => <div className="probe-node-popover-row">{children}</div>;

// 各个详情 popover 的内容，都在父组件里做成纯函数，而不是在 NodeRow 里算好、把算出来的 JSX
// 当"快照"存进 state——那样的话，弹窗打开着的时候节点数据再更新（CPU/RAM/连接数变化、上下线等），
// 弹窗内容也不会跟着变，得关掉重开才能看到新的。现在父组件每次渲染都用最新的 nodes 数据重新算一遍，
// 哪个弹窗开着，内容就跟着 WebSocket 推送实时刷新，交互方式（点击/悬停才展开）本身不变
const buildStatusContent = (node: Node, groupMeta: DeviceGroup | undefined, effectiveAdmin: boolean, groupNames: string) => {
  const isOnline = node.connectionStatus === 'online';
  const monitorOnly = groupMeta?.direction === 'monitor';
  return (
    <>
      <PopRow><b>{node.name} | ID: {node.id}</b></PopRow>
      {effectiveAdmin && !monitorOnly && (
        <PopRow>{tr("端口：")}<span className="inline-block max-w-52 align-top whitespace-normal [overflow-wrap:anywhere]">{node.portRanges || `${node.portSta ?? '—'} - ${node.portEnd ?? '—'}`}</span></PopRow>
      )}
      {effectiveAdmin && <PopRow>{tr("可见用户组：")}{groupNames}</PopRow>}
      {!monitorOnly && <PopRow>{tr("流量倍率：")}{groupMeta?.ratio ?? '—'}</PopRow>}
      {effectiveAdmin && <PopRow>{tr("备注：")}{groupMeta?.remark}</PopRow>}
      {(!effectiveAdmin || monitorOnly) && <PopRow>{tr("状态：")}{isOnline ? tr("在线") : tr("离线")}</PopRow>}
      {!isOnline && node.retainedUntil && <PopRow>{tr("最后状态保留至：")}{formatRetainedUntil(node.retainedUntil)}</PopRow>}
    </>
  );
};
const formatNodeVersion = (version: string) => {
  const build = /^(\d+\.\d+\.\d+)\.(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})Z$/.exec(version);
  if (!build) return { version, buildTime: null };
  const [, base, year, month, day, hour, minute, second] = build;
  return { version: base, buildTime: `${year}-${month}-${day} ${hour}:${minute}:${second}` };
};

const buildOsContent = (node: Node) => {
  const reported = node.connectionStatus === 'online' && node.liveVersion ? formatNodeVersion(node.liveVersion) : null;
  return (
    <>
      <PopRow><b className="inline-flex items-center gap-1.5"><OsLogo name={node.systemInfo?.osName} />{tr("系统")}</b></PopRow>
      <PopRow>{tr("系统：")}{[osDisplayName(node.systemInfo?.osName), node.systemInfo?.osVersion].filter(Boolean).join(' ') || '—'}</PopRow>
      <PopRow>{tr("内核：")}{node.systemInfo?.kernelVersion || '—'}</PopRow>
      <PopRow>{tr("架构：")}{node.systemInfo?.arch || '—'}</PopRow>
      {reported && <PopRow>{tr("节点端版本：")}{reported.version}</PopRow>}
      {reported?.buildTime && <PopRow>{tr("构建时间：")}{reported.buildTime}</PopRow>}
    </>
  );
};
const buildCpuContent = (node: Node) => (
  <>
    <PopRow><b>CPU</b></PopRow>
    <PopRow>{tr("型号：")}{node.systemInfo?.cpuModel || tr("暂无型号信息")}</PopRow>
    <PopRow>{tr("使用率：")}{node.systemInfo?.cpuUsage !== undefined ? `${node.systemInfo.cpuUsage.toFixed(1)}%` : '—'}</PopRow>
  </>
);
const buildRamContent = (node: Node) => (
  <>
    <PopRow><b>RAM</b></PopRow>
    <PopRow>{tr("已用：")}{formatBytes(node.systemInfo?.memoryUsed)}</PopRow>
    <PopRow>{tr("剩余：")}{formatBytes(node.systemInfo?.memoryAvailable)}</PopRow>
    <PopRow>{tr("总量：")}{formatBytes(node.systemInfo?.memoryTotal)}</PopRow>
  </>
);
const buildStorageContent = (node: Node) => (
  <>
    <PopRow>{tr("已用：")}{formatBytes(node.systemInfo?.storageUsed)}</PopRow>
    <PopRow>{tr("剩余：")}{formatBytes(node.systemInfo?.storageFree)}</PopRow>
    <PopRow>{tr("总量：")}{formatBytes(node.systemInfo?.storageTotal)}</PopRow>
  </>
);
// UDP 没有协议层连接状态：优先统计系统追踪的活动 UDP 流；系统不提供流表时回退为应用会话/已连接套接字数
const buildReceiveConnContent = (node: Node) => (
  <>
    <PopRow><b>{tr("当前入站连接数")}</b></PopRow>
    <PopRow>{tr("TCP 连接：")}{node.systemInfo?.inboundTcpConnections ?? '—'}</PopRow>
    <PopRow>{tr("UDP 连接数：")}{node.systemInfo?.inboundUdpConnections ?? '—'}</PopRow>
  </>
);
const buildSendConnContent = (node: Node) => (
  <>
    <PopRow><b>{tr("当前出站连接数")}</b></PopRow>
    <PopRow>{tr("TCP 连接：")}{node.systemInfo?.outboundTcpConnections ?? '—'}</PopRow>
    <PopRow>{tr("UDP 连接数：")}{node.systemInfo?.outboundUdpConnections ?? '—'}</PopRow>
  </>
);

type DetailHandlers = {
  onMouseEnter: (e: React.MouseEvent) => void;
  onMouseLeave: () => void;
  onClick: (e: React.MouseEvent) => void;
};

interface NodeRowProps {
  node: Node;
  /** IPv4 / IPv6 地区（两位国家代码，小写），由后端按服务器地址和连接地址查询 */
  regionV4?: string;
  regionV6?: string;
  detailHandlers: (key: string) => DetailHandlers;
  cardTitle?: string;
  editNote: (id: number) => void;
}

// 节点持续推送系统信息，之前整张表都在一个大 .map() 里内联渲染，
// 任何一个节点的数据更新都会导致所有行重新渲染，节点一多就会看起来卡顿。
// 拆成独立的 memo 组件后，某个节点更新时只有它自己这一行会重渲染。
const NodeRow = memo(function NodeRow({ node, regionV4, regionV6, detailHandlers, cardTitle, editNote }: NodeRowProps) {
  const isOnline = node.connectionStatus === 'online';
  const osName = node.systemInfo?.osName;
  const liveVersion = isOnline ? node.liveVersion : undefined;
  const { cycleStart, cycleUpload, cycleDownload, uploadTraffic, downloadTraffic } = node.systemInfo ?? {};
  const cycleLabel = cycleStart ? tr("周期流量，自 {0} 起累计", new Date(cycleStart).toLocaleString(locale)) : tr("周期流量");
  // 节点离线时没有实时数据，连接数/CPU/RAM/存储的详情卡片没有意义，
  // 只在在线时才可点击查看，离线时不挂载点击/悬停处理器
  const onlineOnlyHandlers = (key: string) => isOnline ? detailHandlers(key) : {};

  return (
    <tr>
      <td>
        <span className={`probe-status probe-clickable ${isOnline ? 'online' : ''}`} {...detailHandlers(`status-${node.id}`)}>
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round" aria-label={isOnline ? tr("在线") : tr("离线")}>
            <circle cx="12" cy="12" r="10" />
            {isOnline ? <path d="M7.8 12.3l2.9 2.9 5.5-5.7" /> : <path d="M9 9l6 6M15 9l-6 6" />}
          </svg>
        </span>
      </td>
      {cardTitle !== undefined && (
        <td>
          <button type="button" className="probe-name" title={tr("编辑机器备注")} onClick={() => editNote(node.id)}>{cardTitle}</button>
        </td>
      )}
      <td>
        {(osName || liveVersion) && (
          <span className="probe-os probe-clickable" {...detailHandlers(`os-${node.id}`)}>
            {osName && <OsLogo name={osName} />}
            <span className="truncate">{osName ? osDisplayName(osName) : tr("系统")}</span>
          </span>
        )}
      </td>
      <td><RegionCell code={regionV4} /></td>
      <td><RegionCell code={regionV6} /></td>
      <td data-label={tr("上行")} className={isOnline ? 'probe-clickable' : ''} {...onlineOnlyHandlers(`conn-send-${node.id}`)}>{formatSpeed(node.systemInfo?.uploadSpeed)}</td>
      <td data-label={tr("下行")} className={isOnline ? 'probe-clickable' : ''} {...onlineOnlyHandlers(`conn-recv-${node.id}`)}>{formatSpeed(node.systemInfo?.downloadSpeed)}</td>
      <td className="probe-uptime" data-label={tr("开机时长")}>{node.systemInfo ? formatUptime(node.systemInfo.uptime) : ''}</td>
      <td className="probe-pair" data-label={tr("流量")}>
        <span title={cycleUpload !== undefined ? cycleLabel : uploadTraffic !== undefined ? tr("网卡累计发送流量") : undefined}>
          {formatTraffic(cycleUpload ?? uploadTraffic)} <UploadIcon className="w-3 h-3 inline-block align-middle" />
        </span>
        <span title={cycleDownload !== undefined ? cycleLabel : downloadTraffic !== undefined ? tr("网卡累计接收流量") : undefined}>
          {formatTraffic(cycleDownload ?? downloadTraffic)} <DownloadIcon className="w-3 h-3 inline-block align-middle" />
        </span>
      </td>
      <td data-label="CPU">
        <div className={`probe-meter probe-meter-${meterTone(node.systemInfo?.cpuUsage)} ${isOnline ? 'probe-clickable' : ''}`} {...onlineOnlyHandlers(`cpu-${node.id}`)}>
          <span style={{ width: `${Math.min(node.systemInfo?.cpuUsage || 0, 100)}%` }} /> <b>{node.systemInfo?.cpuUsage === undefined ? '' : `${node.systemInfo.cpuUsage.toFixed(1)}%`}</b>
        </div>
      </td>
      <td data-label="RAM">
        <div className={`probe-meter probe-meter-${meterTone(node.systemInfo?.memoryUsage)} ${isOnline ? 'probe-clickable' : ''}`} {...onlineOnlyHandlers(`ram-${node.id}`)}>
          <span style={{ width: `${Math.min(node.systemInfo?.memoryUsage || 0, 100)}%` }} /> <b>{node.systemInfo?.memoryUsage === undefined ? '' : `${node.systemInfo.memoryUsage.toFixed(1)}%`}</b>
        </div>
      </td>
      <td data-label={tr("存储")}>
        <div className={`probe-meter probe-meter-${meterTone(node.systemInfo?.storageUsage)} ${isOnline ? 'probe-clickable' : ''}`} {...onlineOnlyHandlers(`storage-${node.id}`)}>
          <span style={{ width: `${Math.min(node.systemInfo?.storageUsage || 0, 100)}%` }} /> <b>{node.systemInfo?.storageUsage === undefined ? '' : `${node.systemInfo.storageUsage.toFixed(1)}%`}</b>
        </div>
      </td>
    </tr>
  );
});

interface ProbeTableProps {
  title: string;
  groupKey: string;
  effectiveAdmin: boolean;
  preferences: ProbePreferences;
  sorting: boolean;
  move: (group: string, ids: number[], index: number, delta: number) => void;
  editNote: NodeRowProps['editNote'];
  members: number[];
  nodes: Node[];
  regionCodes: Record<number, { v4?: string | null; v6?: string | null }>;
  detailHandlers: NodeRowProps['detailHandlers'];
}

const ProbeTable = memo(function ProbeTable({ members, nodes, title, regionCodes, detailHandlers, groupKey, effectiveAdmin, preferences, sorting, move, editNote }: ProbeTableProps) {
  const totalSpeed = (direction: 'uploadSpeed' | 'downloadSpeed') => members.reduce<number | undefined>((sum, index) => {
    const speed = nodes[index].systemInfo?.[direction];
    return speed === undefined ? sum : (sum ?? 0) + speed;
  }, undefined);
  const nodeTitle = (node: Node) => probeTitle(node, preferences, effectiveAdmin);
  const up = totalSpeed('uploadSpeed');
  const down = totalSpeed('downloadSpeed');
  return (
    <section className="probe-group" style={{ containIntrinsicBlockSize: `auto ${80 + members.length * 55}px` }}>
      <div className="probe-group-head">
        <h2 className="probe-title">{title}</h2>
        <div className="probe-totals"><span className="probe-total"><UploadIcon />{formatSpeed(up)}</span><span className="probe-total"><DownloadIcon />{formatSpeed(down)}</span></div>
      </div>
      {sorting ? (
        <ol className="probe-order">
          {members.map((index, i) => {
            const node = nodes[index];
            const shift = (delta: number) => move(groupKey, members.map(member => nodes[member].id), i, delta);
            return (
              <li key={node.id}>
                <span>{i + 1}</span>
                <button type="button" className="probe-name" title={tr("编辑机器备注")} onClick={() => editNote(node.id)}>{nodeTitle(node)}</button>
                <button type="button" aria-label={tr("上移 {0}", nodeTitle(node))} disabled={i === 0} onClick={() => shift(-1)}><UploadIcon /></button>
                <button type="button" aria-label={tr("下移 {0}", nodeTitle(node))} disabled={i === members.length - 1} onClick={() => shift(1)}><DownloadIcon /></button>
              </li>
            );
          })}
        </ol>
      ) : (
        <div className="probe-scroll">
          <table className="probe-table">
            <thead>
              <tr>
                <th>{tr("状态")}</th>
                <th>{tr("系统")}</th>
                <th>{tr("IPv4 地区")}</th>
                <th>{tr("IPv6 地区")}</th>
                <th>{tr("上行")}</th>
                <th>{tr("下行")}</th>
                <th className="probe-uptime">{tr("开机时长")}</th>
                <th className="probe-pair">{tr("流量")}</th>
                <th>CPU</th><th>RAM</th><th>{tr("存储")}</th>
              </tr>
            </thead>
            <tbody>
              {members.map(index => {
                const node = nodes[index];
                return (
                  <NodeRow
                    key={node.id}
                    node={node}
                    cardTitle={preferences.cards ? nodeTitle(node) : undefined}
                    editNote={editNote}
                    regionV4={regionCodes[node.id]?.v4 || undefined}
                    regionV6={regionCodes[node.id]?.v6 || undefined}
                    detailHandlers={detailHandlers}
                  />
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}, (prev, next) =>
  prev.title === next.title && prev.members === next.members && prev.regionCodes === next.regionCodes &&
  prev.detailHandlers === next.detailHandlers && prev.preferences === next.preferences &&
  prev.effectiveAdmin === next.effectiveAdmin && prev.groupKey === next.groupKey && prev.sorting === next.sorting && prev.move === next.move && prev.editNote === next.editNote &&
  next.members.every(index => prev.nodes[index] === next.nodes[index])
);

export default function NodeProbePage() {
  const navigate = useNavigate();
  const admin = isAdmin();
  const { visiblePages } = useMenuPermissions();
  const handleReturnHome = () => {
    const home = canAccessPath('/admin/dashboard', visiblePages) ? '/admin/dashboard' : '/dashboard';
    const goHome = () => navigate(home, { replace: true });
    const source = window.opener;
    try {
      if (source && !source.closed && source.location.origin === window.location.origin) {
        source.focus();
        window.close();
        // 浏览器可能静默拒绝关闭标签页，仍在运行时回到当前账号的主页。
        window.setTimeout(() => {
          if (!window.closed) goHome();
        }, 200);
        return;
      }
    } catch {
      // 原窗口可能已切换到其他站点，浏览器会阻止读取其地址。
    }
    goHome();
  };

  // 浏览器标题：用户名 身份@当前访问的地址或域名
  useFixedTitle(`${localStorage.getItem('name') || ''} ${admin ? tr("管理员") : tr("普通用户")}@${window.location.host}`);
  const userId = JwtUtil.getUserIdFromToken();
  const key = userId != null && Number.isSafeInteger(userId) ? probeKey(userId) : null;
  const [preferences, setPreferences] = useState(() => key ? readProbePreferences(key) : defaults);
  // 排序时仅暂存改动过的分组，保存其他偏好时不会一并提交排序。
  const [draftOrders, setDraftOrders] = useState<ProbePreferences['orders'] | null>(null);
  const sorting = draftOrders !== null;
  const [editingId, setEditingId] = useState<number | null>(null);
  const effectiveAdmin = admin && !preferences.viewAsUser;
  const [siteDark, setSiteDark] = useState(() => document.documentElement.classList.contains('dark'));
  const dark = preferences.theme ? preferences.theme === 'dark' : siteDark;

  useEffect(() => {
    const observer = new MutationObserver(() => setSiteDark(document.documentElement.classList.contains('dark')));
    observer.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] });
    const sync = (event: StorageEvent) => {
      if (key && (event.key === key || event.key === null)) {
        setPreferences(readProbePreferences(key));
        if (!event.newValue) { setDraftOrders(null); setEditingId(null); }
      }
    };
    window.addEventListener('storage', sync);
    return () => { observer.disconnect(); window.removeEventListener('storage', sync); };
  }, [key]);

  const update = useCallback((changes: Partial<ProbePreferences>) => {
    const next = { ...preferences, ...changes };
    setPreferences(next);
    try {
      if (key) localStorage.setItem(key, JSON.stringify(next));
    } catch {
      notifyProbe(tr("无法保存本地偏好"));
    }
  }, [key, preferences]);

  const reset = () => {
    try {
      clearProbePreferences();
      setPreferences(defaults);
      setDraftOrders(null);
      notifyProbe(tr("本地偏好已清空"));
    } catch {
      notifyProbe(tr("无法清空本地偏好"));
    }
  };

  const toggleSort = () => {
    if (!draftOrders) {
      setDraftOrders({});
      return;
    }
    if (Object.keys(draftOrders).length) update({ orders: { ...preferences.orders, ...draftOrders } });
    setDraftOrders(null);
  };

  const move = useCallback((group: string, ids: number[], index: number, delta: number) => {
    [ids[index], ids[index + delta]] = [ids[index + delta], ids[index]];
    setDraftOrders(current => ({ ...current, [group]: ids }));
  }, []);
  const [nodes, setNodes] = useState<Node[]>([]); const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState<{ message: string; detail: string } | null>(null);
  const [roster, setRoster] = useState<Node[]>([]);
  const [groups, setGroups] = useState<DeviceGroup[]>([]);
  const [nodeGroups, setNodeGroups] = useState<Array<{ id: number; name: string | null; nodeIds: number[] }>>([]);
  const [userGroups, setUserGroups] = useState<GroupLabelSource[]>([]);
  const [regionCodes, setRegionCodes] = useState<Record<number, { v4?: string | null; v6?: string | null }>>({});

  // 状态图标点击/悬停的详情 popover：只记 key（标识是哪个节点）和定位信息，内容在渲染时用
  // buildStatusContent 现算，而不是在打开那一刻把内容存成快照——这样弹窗开着的时候如果节点状态
  // 更新了（比如离线/上线），能跟着刷新，不用关掉重开才看得到新数据
  const [detailKey, setDetailKey] = useState<string | null>(null);
  const [detailRect, setDetailRect] = useState<{ top: number; left: number; bottom: number } | null>(null);
  const [pinnedDetailKey, setPinnedDetailKey] = useState<string | null>(null);

  const socketRef = useRef<WebSocket | null>(null);
  const [connectionNoticePending, setConnectionNoticePending] = useState(false);
  useEffect(() => {
    if (!connectionNoticePending || loading || loadError) return;
    notifyProbe(tr("实时通道建立"), connectionToastId);
    setConnectionNoticePending(false);
  }, [connectionNoticePending, loading, loadError]);

  const popoverRef = useRef<HTMLDivElement>(null);
  const groupRequest = useRef(0);
  const nodeListRequest = useRef(0);

  const loadDeviceGroups = useCallback(async () => {
    const request = ++groupRequest.current;
    const response = await getProbeDeviceGroups();
    if (response.code !== 0) return;
    const deviceGroups = response.data || [];
    if (request === groupRequest.current) setGroups(deviceGroups);
  }, []);

  const load = useCallback(async () => {
    const request = ++nodeListRequest.current;
    setLoading(true);
    try {
      const [nodeResponse, userGroupResponse, nodeGroupResponse] = await Promise.all([getProbeNodes(), getUserGroupNames(), getProbeNodeGroups(), loadDeviceGroups()]);
      if (request !== nodeListRequest.current) return;
      if (nodeResponse.code !== 0) throw new Error(tr(nodeResponse.msg || "节点列表请求失败"));
      if (!Array.isArray(nodeResponse.data)) {
        setLoadError({ message: tr("服务端返回了无法识别的节点状态。"), detail: tr("Error: 节点状态不是数组") });
        return;
      }
      if (nodeGroupResponse.code !== 0 || !Array.isArray(nodeGroupResponse.data)) throw new Error(tr(nodeGroupResponse.msg || "节点分组请求失败"));
      setNodeGroups(nodeGroupResponse.data);
      setLoadError(null);
      const visibleNodes: Node[] = nodeResponse.data;
      setRoster(visibleNodes);
      // 离线但还在保留期内的节点，先显示离线前最后一次上报的状态
      const now = Date.now();
      setNodes(current => {
        const previous = new Map(current.map(node => [node.id, node]));
        return visibleNodes.map(node => {
          const retained = node.status !== 1 && node.retainedInfo && node.retainedUntil && node.retainedUntil > now;
          const cached = previous.get(node.id);
          const live = node.status === 1 && cached?.connectionStatus === 'online' ? cached : undefined;
          let systemInfo: Node['systemInfo'] = live?.systemInfo ?? null;
          if (retained) {
            try {
              systemInfo = toSystemInfo(JSON.parse(node.retainedInfo as string), null);
            } catch {
              systemInfo = null;
            }
          }
          // 节点列表里的 version 是历史值，只沿用本次系统信息上报的版本。
          return { ...node, connectionStatus: node.status === 1 ? 'online' : 'offline', liveVersion: live?.liveVersion, systemInfo, retainedUntil: retained && systemInfo ? node.retainedUntil : null };
        });
      });
      if (userGroupResponse.code === 0) setUserGroups(userGroupResponse.data || []);
    } catch (error) {
      if (request === nodeListRequest.current) {
        setLoadError({ message: tr("无法获取节点状态。"), detail: String(error) });
      }
    } finally {
      if (request === nodeListRequest.current) setLoading(false);
    }
  }, [loadDeviceGroups]);

  const closeDetail = useCallback(() => { setDetailKey(null); setDetailRect(null); setPinnedDetailKey(null); }, []);
  const editNote = useCallback((id: number) => { closeDetail(); setEditingId(id); }, [closeDetail]);
  const editingNode = editingId == null ? undefined : roster.find(node => node.id === editingId);

  // 设备离线保留期到了：清空离线设备保留的最后状态（每 15 秒检查一次，没有到期的不触发重新渲染）
  useEffect(() => {
    const timer = setInterval(() => {
      setNodes(current => {
        const now = Date.now();
        if (!current.some(node => node.retainedUntil && node.retainedUntil <= now)) return current;
        return current.map(node => node.retainedUntil && node.retainedUntil <= now ? { ...node, systemInfo: null, retainedUntil: null } : node);
      });
    }, 15000);
    return () => clearInterval(timer);
  }, []);

  // 移动端窄屏下，弹出的详情卡片若直接贴着触发元素的左边缘定位，很容易超出屏幕右边界被切掉一半，
  // 这里在卡片实际渲染出尺寸后，按视口边界纠正一次位置（水平不超出左右边界，垂直放不下时改往上弹）
  useLayoutEffect(() => {
    if (!detailKey || !detailRect || !popoverRef.current) return;
    const el = popoverRef.current;
    const margin = 8;
    const rect = el.getBoundingClientRect();

    let left = detailRect.left;
    if (left + rect.width > window.innerWidth - margin) {
      left = window.innerWidth - rect.width - margin;
    }
    if (left < margin) left = margin;

    let top = detailRect.bottom + margin;
    if (top + rect.height > window.innerHeight - margin) {
      const above = detailRect.top - rect.height - margin;
      top = above > margin ? above : margin;
    }

    el.style.left = `${left}px`;
    el.style.top = `${top}px`;
  }, [detailKey, detailRect]);

  useEffect(() => {
    if (!pinnedDetailKey) return;
    const closeOutside = (event: MouseEvent) => {
      if (event.target instanceof Node && !popoverRef.current?.contains(event.target)) closeDetail();
    };
    document.addEventListener('click', closeOutside);
    window.addEventListener('scroll', closeDetail, true);
    return () => { document.removeEventListener('click', closeOutside); window.removeEventListener('scroll', closeDetail, true); };
  }, [pinnedDetailKey, closeDetail]);

  // 生成某个可点击/悬停单元格的事件处理器：桌面端悬停显示，桌面/移动端点击可"钉住"（再点一次关闭）。
  // 悬停切换详情时保持回调稳定，避免整张节点表重绘。
  const detailHandlers = useCallback((key: string): DetailHandlers => ({
    onMouseEnter: (e) => {
      if (pinnedDetailKey) return;
      const rect = e.currentTarget.getBoundingClientRect();
      setDetailRect({ top: rect.top, left: rect.left, bottom: rect.bottom });
      setDetailKey(key);
    },
    onMouseLeave: () => { if (!pinnedDetailKey) closeDetail(); },
    onClick: (e) => {
      e.stopPropagation();
      if (pinnedDetailKey === key) { closeDetail(); return; }
      const rect = e.currentTarget.getBoundingClientRect();
      setDetailRect({ top: rect.top, left: rect.left, bottom: rect.bottom });
      setDetailKey(key); setPinnedDetailKey(key);
    }
  }), [pinnedDetailKey, closeDetail]);

  const { foregroundMs, backgroundMs } = preferences;
  const intervalMs = useRef(foregroundMs);
  const reschedule = useRef<() => void>();
  useEffect(() => {
    const applyInterval = () => {
      intervalMs.current = document.hidden ? backgroundMs : foregroundMs;
      reschedule.current?.();
    };
    applyInterval();
    document.addEventListener('visibilitychange', applyInterval);
    return () => document.removeEventListener('visibilitychange', applyInterval);
  }, [foregroundMs, backgroundMs]);

  // 管理端 WebSocket：之前断线后不会自动重连，导致页面停留在断线前的旧数据（例如节点重启后开机时长看起来没变，
  // 实际上只是没再收到新的推送）。这里加上断线自动重连，并在重连前重新拉取一次最新状态。
  useEffect(() => {
    let active = true;
    let reconnectTimer: ReturnType<typeof setTimeout> | null = null;

    let lastFlush: number | undefined;
    let batchTimer: number | undefined;
    let pending = new Map<number, { info: Record<string, unknown>; previous?: Record<string, unknown>; liveVersion?: string }>();
    const flush = () => {
      window.clearTimeout(batchTimer);
      batchTimer = undefined;
      if (!pending.size) return;
      lastFlush = performance.now();
      const updates = pending;
      pending = new Map();
      setNodes(current => current.map(node => {
        const sample = updates.get(node.id);
        if (!sample) return node;
        const previous = sample.previous ? toSystemInfo(sample.previous, null) :
          node.connectionStatus === 'online' ? node.systemInfo : null;
        return { ...node, connectionStatus: 'online', retainedUntil: null,
          systemInfo: toSystemInfo(sample.info, previous), liveVersion: sample.liveVersion };
      }));
    };

    // 后台标签页可能暂停动画帧。用一次性定时器合并推送，切回前台时立即显示最新数据。
    const schedule = () => {
      if (!pending.size || batchTimer !== undefined) return;
      const delay = lastFlush === undefined ? 0 : Math.max(0, lastFlush + intervalMs.current - performance.now());
      batchTimer = window.setTimeout(flush, delay);
    };
    reschedule.current = () => {
      window.clearTimeout(batchTimer);
      batchTimer = undefined;
      if (document.hidden) schedule();
      else flush();
    };

    const connect = () => {
      const baseUrl = axios.defaults.baseURL || (import.meta.env.VITE_API_BASE ? `${import.meta.env.VITE_API_BASE}/api/v1/` : '/api/v1/');
      const url = baseUrl.replace(/^http/, 'ws').replace(/\/api\/v1\/$/, '') + `/systeminfo?type=0&probeBatch=1&secret=${localStorage.getItem('token')}`;
      const socket = new WebSocket(url);
      socketRef.current = socket;

      socket.onopen = () => {
        if (!active || socketRef.current !== socket) return;
        setConnectionNoticePending(true);
      };

      socket.onmessage = (event) => {
        if (!active || socketRef.current !== socket) return;
        try {
          const message = JSON.parse(event.data);
          if (message.type === 'deviceGroupOrderChanged') {
            void loadDeviceGroups().catch(() => {});
            return;
          }
          if (message.type === 'nodeGroupsChanged' || message.type === 'deviceGroupVisibilityChanged' || message.type === 'deviceOfflineConfigChanged') {
            closeDetail();
            void load().catch(() => {});
            return;
          }
          if (message.type === 'info' || message.type === 'infoBatch') {
            const samples = message.type === 'info' ? [message] : message.data;
            if (!Array.isArray(samples)) return;
            for (const sample of samples) {
              if (!sample) continue;
              const nodeId = Number(sample.id);
              const info = typeof sample.data === 'string' ? JSON.parse(sample.data) : sample.data;
              if (!info || typeof info !== 'object' || Array.isArray(info)) continue;
              const liveVersion = typeof sample.version === 'string' ? sample.version.trim() || undefined : undefined;
              pending.set(nodeId, { previous: pending.get(nodeId)?.info, info, liveVersion });
            }
            schedule();
            return;
          }
          if (message.type !== 'status') return;
          const nodeId = Number(message.id);
          flush();
          setNodes(current => current.map(node => {
            if (node.id !== nodeId) return node;
            if (message.data === 1) {
              return { ...node, connectionStatus: 'online', retainedUntil: null, systemInfo: node.connectionStatus === 'online' ? node.systemInfo : null, liveVersion: undefined };
            }
            // 保留期内保留最后状态；未开启或已过期时清空状态。
            if (typeof message.retainedUntil === 'number') {
              const keep = message.retainedUntil > Date.now() && node.systemInfo;
              return {
                ...node, connectionStatus: 'offline', liveVersion: undefined, retainedUntil: keep ? message.retainedUntil : null,
                systemInfo: keep && node.systemInfo ? { ...node.systemInfo, uploadSpeed: undefined, downloadSpeed: undefined } : null,
              };
            }
            return { ...node, connectionStatus: 'offline', liveVersion: undefined, retainedInfo: null, retainedUntil: null, systemInfo: null };
          }));
        } catch {}
      };

      socket.onclose = () => {
        if (!active || socketRef.current !== socket) return;
        setConnectionNoticePending(false);
        toast.dismiss(connectionToastId);
        flush();
        lastFlush = undefined;
        socketRef.current = null;
        setNodes(current => current.map(node => node.connectionStatus === 'online' ? {
          ...node, liveVersion: undefined,
          systemInfo: node.systemInfo ? { ...node.systemInfo, uploadSpeed: undefined, downloadSpeed: undefined } : null,
        } : node));
        // 非主动关闭（组件卸载）时才重连：3 秒后重新拉取一次节点状态并重建连接
        reconnectTimer = setTimeout(() => { load(); connect(); }, 3000);
      };
    };

    load();
    connect();

    return () => {
      active = false;
      toast.remove(connectionToastId);
      reschedule.current = undefined;
      window.clearTimeout(batchTimer);
      pending.clear();
      if (reconnectTimer) clearTimeout(reconnectTimer);
      socketRef.current?.close();
    };
  }, [closeDetail, load, loadDeviceGroups]);

  // 面板按已有地址查询地区，仅返回国家代码。首次结果不全时补查一次，之后定期刷新。
  useEffect(() => {
    if (loading) return;
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout>;
    const refresh = async (first: boolean) => {
      let incomplete = true;
      try {
        const res = await getNodeRegions();
        if (!cancelled && res.code === 0) {
          const next: typeof regionCodes = {};
          for (const item of res.data || []) {
            next[item.id] = { v4: item.v4, v6: item.v6 };
          }
          setRegionCodes(next);
          incomplete = Object.values(next).some(region => !region.v4 || !region.v6);
        }
      } catch {
        // 请求失败时保留上次显示的国旗。
      }
      if (!cancelled) {
        timer = setTimeout(() => void refresh(false), first && incomplete ? 12000 : 30 * 60 * 1000);
      }
    };
    void refresh(true);
    return () => {
      cancelled = true;
      clearTimeout(timer);
    };
  }, [loading]);

  const groupMetaByNodeId = useMemo(() => {
    const map = new Map<number, DeviceGroup>();
    groups.forEach(group => { if (group.nodeId) map.set(group.nodeId, group); });
    return map;
  }, [groups]);

  const hiddenProbeNodeIds = useMemo(
    () => new Set(groups.filter(group => group.hideInProbe === 2).map(group => group.nodeId)),
    [groups],
  );

  const probeGroups = useMemo(() => {
    const names = new Map(userGroups.map(group => [String(group.id), groupLabel(group)]));
    const indexById = new Map(roster.map((node, index) => [node.id, index]));
    const visible = new Set<number>();
    const titlesByNode = new Map<number, Set<string>>();
    const assigned = new Set<number>();

    function addVisible(title: string, index: number) {
      visible.add(index);
      const id = roster[index].id;
      const titles = titlesByNode.get(id) ?? new Set<string>();
      titles.add(title);
      titlesByNode.set(id, titles);
    }

    // 设备组按管理端的排序返回，同一节点在同一权限分组只统计一次。
    for (const group of groups) {
      const index = indexById.get(group.nodeId);
      if (index === undefined) continue;
      assigned.add(index);
      if (hiddenProbeNodeIds.has(group.nodeId) || (!effectiveAdmin && group.hideInProbe)) continue;
      if (group.ownerUserId != null) {
        addVisible(tr("仅所属用户可见"), index);
      } else if (!group.userGroupIds?.length) {
        addVisible(tr("所有用户可见"), index);
      } else {
        for (const id of group.userGroupIds) addVisible(names.get(String(id)) || `#${id}`, index);
      }
    }
    roster.forEach((_, index) => {
      if (!assigned.has(index)) addVisible(tr("未分组"), index);
    });
    const membersByNode = new Map<number, number[][]>();
    const sections = nodeGroups.map(group => {
      const members: number[] = [];
      for (const id of group.nodeIds) {
        const lists = membersByNode.get(id) ?? [];
        lists.push(members);
        membersByNode.set(id, lists);
      }
      const name = group.name?.trim();
      const title = hasGroupName(name) ? `${name} | ID: ${group.id}` : `ID: ${group.id}`;
      return { key: String(group.id), title, members };
    });
    const ungrouped: number[] = [];
    for (const index of visible) {
      const lists = membersByNode.get(roster[index].id);
      if (lists) lists.forEach(members => members.push(index));
      else ungrouped.push(index);
    }
    if (ungrouped.length) sections.push({ key: 'unassigned', title: tr("未分组"), members: ungrouped });
    for (const section of sections) {
      section.members = orderMembers(section.members, roster, draftOrders?.[section.key] ?? preferences.orders[section.key]);
    }
    return { sections: sections.filter(section => section.members.length > 0), titlesByNode };
  }, [roster, groups, userGroups, nodeGroups, effectiveAdmin, hiddenProbeNodeIds, preferences.orders, draftOrders]);

  // 状态详情 popover 的实际内容：每次渲染都从当前最新的 nodes/groupMetaByNodeId 现算，
  // 而不是打开时存一份快照，这样弹窗开着的时候节点数据更新了也能跟着刷新
  const detailKind = detailKey ? detailKey.slice(0, detailKey.lastIndexOf('-')) : null;
  const detailNode = detailKey ? nodes.find(n => n.id === Number(detailKey.slice(detailKey.lastIndexOf('-') + 1))) : undefined;
  const detailContent = useMemo(() => {
    if (!detailNode) return null;
    switch (detailKind) {
      case 'status': return buildStatusContent(detailNode, groupMetaByNodeId.get(detailNode.id), effectiveAdmin, [...(probeGroups.titlesByNode.get(detailNode.id) ?? [])].join(tr("、")) || '—');
      case 'os': return buildOsContent(detailNode);
      case 'cpu': return buildCpuContent(detailNode);
      case 'ram': return buildRamContent(detailNode);
      case 'storage': return buildStorageContent(detailNode);
      case 'conn-recv': return buildReceiveConnContent(detailNode);
      case 'conn-send': return buildSendConnContent(detailNode);
      default: return null;
    }
  }, [detailNode, detailKind, groupMetaByNodeId, effectiveAdmin, probeGroups]);

  if (loading && !loadError) {
    return (
      <main className="grid min-h-[100dvh] place-items-center bg-[#141416] text-[#dedade]">
        <div role="status" className="flex items-center gap-5 text-2xl font-semibold">
          <span aria-hidden="true" className="h-12 w-12 rounded-full border-[5px] border-transparent border-r-[#cfbafa] motion-safe:animate-spin" />
          {tr("正拉取数据")}
        </div>
      </main>
    );
  }

  return (
    <main className={`probe-page min-h-screen ${dark ? "probe-dark dark" : "light"} ${preferences.cards ? "probe-cards" : ""}`}>
      <header className="probe-topbar" {...(loadError ? { inert: '' } : {})}>
        <div className="probe-brand">
          {!loadError && <Button className="probe-nav-action" size="sm" variant="flat" color="default" onPress={handleReturnHome} startContent={<svg className="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M3 12l9-9 9 9M5 10v10a1 1 0 001 1h4a1 1 0 001-1v-4a1 1 0 011-1h2a1 1 0 011 1v4a1 1 0 001 1h4a1 1 0 001-1V10" /></svg>}>
            {tr("返回主页")}
          </Button>}
        </div>
        <div className="flex flex-wrap justify-end gap-2 items-center">
          {sorting && (
            <div className="probe-sort-actions">
              <button type="button" className="probe-nav-action" onClick={() => setDraftOrders(null)}>
                <ProbeIcon name="discard" />{tr("放弃修改")}
              </button>
              <button type="button" className="probe-nav-action" onClick={toggleSort}>
                <ProbeIcon name="check" />{tr("完成")}
              </button>
            </div>
          )}
          <LanguageSwitch />
          <StyleThemeToggle />
          <ProbeSettings admin={admin} dark={dark} preferences={preferences} update={update}
            reset={reset} sorting={sorting} toggleSort={toggleSort} closeDetail={closeDetail} />
        </div>
      </header>

      <div className="probe-content" {...(loadError ? { inert: '' } : {})}>
        {probeGroups.sections.length === 0 ? (
          <div className="probe-empty">
            <EmptyState className="pb-3" text={tr("暂无节点数据")} />
          </div>
        ) : (
          <div className="probe-groups">
            {probeGroups.sections.map(group => (
              <ProbeTable key={group.key} title={group.title} members={group.members} nodes={nodes}
                groupKey={group.key} effectiveAdmin={effectiveAdmin} preferences={preferences} sorting={sorting} move={move} editNote={editNote}
                regionCodes={regionCodes} detailHandlers={detailHandlers} />
            ))}
          </div>
        )}
      </div>

      {editingNode && !loadError && (
        <ProbeDialog title={tr("编辑机器备注")} action={tr("保存")} onClose={() => setEditingId(null)}
          onConfirm={form => {
            const notes = { ...preferences.notes };
            const note = String(form.get('note') ?? '').trim();
            if (note) notes[editingNode.id] = note;
            else delete notes[editingNode.id];
            const exitIps = { ...preferences.exitIps };
            if (effectiveAdmin) {
              const ip = String(form.get('exitIp') ?? '').trim();
              if (ip) exitIps[editingNode.id] = ip;
              else delete exitIps[editingNode.id];
            }
            update({ notes, exitIps });
            setEditingId(null);
          }}>
          <label>{editingNode.name} | ID: {editingNode.id}
            <input name="note" defaultValue={preferences.notes[editingNode.id]} maxLength={100} placeholder={tr("仅保存在此浏览器")} />
          </label>
          {effectiveAdmin && <>
            <label>{tr("出口 IP")}
              <input name="exitIp" maxLength={45} defaultValue={preferences.exitIps[editingNode.id]}
                placeholder="IPv4 / IPv6" onChange={event => {
                  const value = event.target.value.trim();
                  event.target.setCustomValidity(value && !isExitIp(value) ? tr("请输入有效的 IPv4 或 IPv6 地址") : '');
                }} />
            </label>
            <p>{tr("出口 IP 由你手动填写，仅保存在此浏览器。留空时显示节点名称。")}</p>
          </>}
        </ProbeDialog>
      )}
      {loadError && (
        <div className="error-blur fixed inset-0 z-50 overflow-auto pt-[10dvh]">
          <section role="alert" className="error-blur mx-auto w-[calc(100%-2rem)] rounded-lg px-4 py-7 text-center sm:w-1/2">
            <h1 className="text-[28px] font-semibold leading-9">{tr("错误")}</h1>
            <p className="mt-1 text-sm font-semibold leading-5">{loadError.message}</p>
            <p className="mt-1 break-words text-sm font-semibold leading-5">{loadError.detail}</p>
            <Button className="mt-4" color="primary" size="sm" onPress={handleReturnHome}>{tr("返回主页")}</Button>
          </section>
        </div>
      )}
      {!loadError && detailKey && detailRect && createPortal(
        <div ref={popoverRef} className={`probe-node-popover open ${dark ? "probe-dark" : ""}`} style={{ position: 'fixed', top: detailRect.bottom + 8, left: detailRect.left, maxWidth: 'calc(100vw - 16px)' }}>
          {detailContent}
        </div>,
        document.body
      )}
    </main>
  );
}
