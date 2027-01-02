import { tr } from "../i18n/index.ts";
import { formatRechargeTrendLabel } from "@/utils/time";
import { TipButton } from "@/components/tip-button";
import { HelpTooltip } from "@/components/help-tooltip";
import { BarChartOutlined, FilterFilled, InfoCircleOutlined, TableOutlined } from "@/components/ant-icons";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { nextSort, SortableHeader } from "@/components/table-sort";
import { Input } from "@heroui/input";
import { Popover, PopoverTrigger, PopoverContent } from "@heroui/popover";
import { Table, TableBody, TableCell, TableColumn, TableHeader, TableRow } from "@heroui/table";
import type { SortDescriptor } from "@heroui/table";
import { useCallback, useEffect, useMemo, useState } from "react";
import { BarChart, Bar, LineChart, Line, XAxis, YAxis, Tooltip, ResponsiveContainer, LabelList } from "recharts";

import { StatCell } from "@/components/stat-cell";
import { EmptyState } from "@/components/empty-state";
import { getAllUsers, getTaskQueueHealth, getDashboardFlowStats, getDashboardRechargeStats } from "@/api";

type User = { id: number; user: string; name?: string; inFlow?: number; outFlow?: number };
type TaskQueueHealth = { running: boolean; queuedCount: number; retryingCount: number; exhaustedCount: number; successLastHour: number };
type RankRow = { name: string | null; value: number; missingNameId?: number };
type FlowStats = {
  todayTotal: number; yesterdayTotal: number;
  todayUserRanking: RankRow[]; yesterdayUserRanking: RankRow[];
  todayNodeRanking: RankRow[]; yesterdayNodeRanking: RankRow[];
};
const EMPTY_FLOW_STATS: FlowStats = { todayTotal: 0, yesterdayTotal: 0, todayUserRanking: [], yesterdayUserRanking: [], todayNodeRanking: [], yesterdayNodeRanking: [] };

const currency = (amount: number) => `${amount.toFixed(2)} CNY`;
const formatFlow = (value: number) => value === 0 ? '0.00 GiB' : value < 1024 ** 2 ? `${(value / 1024).toFixed(2)} KiB` : value < 1024 ** 3 ? `${(value / 1024 ** 2).toFixed(2)} MiB` : `${(value / 1024 ** 3).toFixed(2)} GiB`;

const TableIcon = () => <TableOutlined />;
const ChartIcon = () => <BarChartOutlined />;

// 充值趋势迷你折线图：「今日充值」「本月充值」两格右侧用的是同一个组件，
// 只是喂进去的趋势数据范围不同（按天 14 天 / 按月 6 个月）
type TrendPoint = { label: string; amount: number };
type RechargeStats = {
  today: number; yesterday: number; thisMonth: number; lastMonth: number;
  dailyTrend: TrendPoint[]; monthlyTrend: TrendPoint[];
};
const RechargeTrend = ({ data }: { data: TrendPoint[] }) => (
  <div className="hidden sm:block h-12 w-32 flex-shrink-0">
    <ResponsiveContainer width="100%" height="100%">
      <LineChart data={data} margin={{ top: 3, right: 4, bottom: 3, left: 4 }}>
        <Tooltip
          cursor={{ stroke: 'currentColor', strokeOpacity: 0.15 }}
          content={({ active, payload }) => {
            if (!active || !payload || !payload.length) return null;
            const row = payload[0].payload as TrendPoint;
            return (
              <div className="bg-white dark:bg-default-100 border border-default-200 rounded-lg px-2 py-1 text-[11px] shadow-lg">
                <p className="text-default-500">{formatRechargeTrendLabel(row.label)}</p>
                <p className="font-medium text-foreground">{currency(row.amount)}</p>
              </div>
            );
          }}
        />
        <Line type="monotone" dataKey="amount" strokeWidth={2} dot={false} activeDot={false} className="stroke-[#2a78d6] dark:stroke-[#3987e5]" />
      </LineChart>
    </ResponsiveContainer>
  </div>
);

// 排行卡片的表头筛选与排序（样式与转发规则表格一致）：「排名」「总流量」列可点击排序，
// 「用户 / 节点」列表头有漏斗图标，点开按名称关键字筛选；筛选和排序后保留原始名次，表格与图表视图共用同一份结果
const IconFilter = () => <FilterFilled />;
function RankTable({ title, rows: allRows, kind }: { title: string; rows: RankRow[]; kind: 'flow' | 'node' }) {
  const [view, setView] = useState<'table' | 'chart'>('table');
  const [keyword, setKeyword] = useState('');
  const [sortDescriptor, setSortDescriptor] = useState<SortDescriptor | undefined>(undefined);
  const noun = kind === 'node' ? tr("节点") : tr("用户");
  const trimmed = keyword.trim().toLowerCase();
  const ranked = useMemo(() => allRows.map((row, index) => ({
    ...row,
    rank: index + 1,
    name: row.missingNameId == null ? (row.name ?? '')
      : kind === 'node' ? tr("节点#{0}", row.missingNameId) : tr("用户{0}", row.missingNameId),
  })), [allRows, kind]);
  const rows = useMemo(() => {
    const filtered = ranked.filter(row => !trimmed || row.name.toLowerCase().includes(trimmed));
    if (!sortDescriptor?.column) return filtered;
    const dir = sortDescriptor.direction === 'descending' ? -1 : 1;
    const key = sortDescriptor.column === 'value' ? 'value' : 'rank';
    return [...filtered].sort((a, b) => (a[key] - b[key]) * dir);
  }, [ranked, trimmed, sortDescriptor]);
  const filtering = trimmed !== '';
  return (
    <Card className="dashboard-panel min-w-0" shadow="none">
      <CardHeader className="flex min-h-14 items-center justify-between border-b border-default-200 px-4 py-2 sm:px-6">
        <h2 className="text-base font-semibold">{title}</h2>
        {allRows.length > 0 && <div className="flex items-center gap-1">
          <TipButton isIconOnly size="sm" variant={view === 'table' ? 'flat' : 'light'} color="default" onPress={() => setView('table')} title={tr("表格视图")}><TableIcon /></TipButton>
          <TipButton isIconOnly size="sm" variant={view === 'chart' ? 'flat' : 'light'} color="default" onPress={() => setView('chart')} title={tr("图表视图")}><ChartIcon /></TipButton>
        </div>}
      </CardHeader>
      <CardBody className="min-h-[27px] p-0">
        {allRows.length === 0 ? null : view === 'table' ? (
          <Table removeWrapper aria-label={title} sortDescriptor={sortDescriptor} onSortChange={(next) => setSortDescriptor(nextSort(sortDescriptor, next))} classNames={{ th: "management-table-heading", td: "management-table-cell", sortIcon: "hidden" }}>
            <TableHeader>
              <TableColumn key="rank" allowsSorting><SortableHeader label={tr("排名")} columnKey="rank" sort={sortDescriptor} /></TableColumn>
              <TableColumn key="name">
                <div className="flex items-center gap-1.5">
                  {noun}
                  <Popover placement="bottom-start">
                    <PopoverTrigger>
                      <button
                        type="button"
                        aria-label={tr("筛选{0}", noun)}
                        title={tr("筛选{0}", noun)}
                        className={`table-filter-button inline-flex items-center justify-center rounded p-0.5 transition-colors ${filtering ? 'text-primary' : 'text-default-400 hover:text-default-600'}`}
                      >
                        <IconFilter />
                      </button>
                    </PopoverTrigger>
                    <PopoverContent>
                      <div className="p-2 w-48">
                        <Input
                          aria-label={tr("筛选{0}", noun)} size="sm" variant="bordered" autoComplete="off" isClearable
                          placeholder={tr("输入{0}名称", noun)}
                          value={keyword} onValueChange={setKeyword}
                        />
                      </div>
                    </PopoverContent>
                  </Popover>
                </div>
              </TableColumn>
              <TableColumn key="value" allowsSorting><SortableHeader label={tr("总流量")} columnKey="value" sort={sortDescriptor} /></TableColumn>
            </TableHeader>
            <TableBody emptyContent={<EmptyState text={tr("没有符合条件的数据")} />}>
              {rows.map((row) => <TableRow key={`${row.name}-${row.rank}`}><TableCell>{row.rank}</TableCell><TableCell>{row.name}</TableCell><TableCell>{formatFlow(row.value)}</TableCell></TableRow>)}
            </TableBody>
          </Table>
        ) : rows.length === 0 ? (
          <EmptyState text={tr("没有符合条件的数据")} />
        ) : (
          <div className="p-4" style={{ height: Math.max(160, rows.length * 36) }}>
            <ResponsiveContainer width="100%" height="100%">
              <BarChart data={rows} layout="vertical" margin={{ top: 4, right: 36, bottom: 4, left: 4 }} barCategoryGap={8}>
                <XAxis type="number" hide />
                <YAxis type="category" dataKey="name" width={90} tickLine={false} axisLine={false} tick={{ fontSize: 12 }} />
                <Tooltip
                  cursor={false}
                  content={({ active, payload }) => {
                    if (!active || !payload || !payload.length) return null;
                    const row = payload[0].payload as { name: string; value: number };
                    return (
                      <div className="bg-white dark:bg-default-100 border border-default-200 rounded-lg shadow-lg px-3 py-2 text-xs">
                        <p className="text-default-500">{row.name}</p>
                        <p className="font-medium text-foreground">{formatFlow(row.value)}</p>
                      </div>
                    );
                  }}
                />
                <Bar dataKey="value" radius={[0, 4, 4, 0]} maxBarSize={20} className="fill-[#2a78d6] dark:fill-[#3987e5]">
                  <LabelList dataKey="value" position="right" formatter={(value: any) => formatFlow(Number(value))} className="fill-default-500 text-[11px]" />
                </Bar>
              </BarChart>
            </ResponsiveContainer>
          </div>
        )}
      </CardBody>
    </Card>
  );
}

export default function AdminDashboardPage() {
  const [users, setUsers] = useState<User[]>([]);
  const [rechargeStats, setRechargeStats] = useState<RechargeStats | null>(null);
  const [queueHealth, setQueueHealth] = useState<TaskQueueHealth | null>(null);
  const [flowStats, setFlowStats] = useState<FlowStats>(EMPTY_FLOW_STATS);
  const loadData = useCallback(async () => {
    const [userResponse, rechargeResponse, taskQueueResponse, flowStatsResponse] = await Promise.all([
      getAllUsers({ current: 1, size: 1000 }), getDashboardRechargeStats(), getTaskQueueHealth(), getDashboardFlowStats(),
    ]);
    if (userResponse.code === 0) setUsers(userResponse.data || []);
    if (rechargeResponse.code === 0) setRechargeStats(rechargeResponse.data || null);
    if (taskQueueResponse.code === 0) setQueueHealth(taskQueueResponse.data || null);
    if (flowStatsResponse.code === 0) setFlowStats({ ...EMPTY_FLOW_STATS, ...flowStatsResponse.data });
  }, []);
  useEffect(() => { loadData(); }, [loadData]);

  const queuePending = queueHealth ? queueHealth.queuedCount + queueHealth.retryingCount + queueHealth.exhaustedCount : 0;

  return <div className="dashboard-home grid w-full min-w-0 gap-3.5 p-3.5">
    <section className="dashboard-panel overflow-hidden">
      <div className="flex min-h-14 items-center border-b border-default-200 px-4 sm:px-6"><h2 className="text-base font-semibold">{tr("数据一览")}</h2></div>
      <div className="grid grid-cols-2 sm:px-4 sm:py-[15px] sm:[&>*]:min-h-32 sm:[&>*]:px-8 sm:[&>*]:py-4 [&_p:first-child]:text-sm">
        <StatCell label={tr("今日充值")} value={rechargeStats ? currency(rechargeStats.today) : '—'} chart={rechargeStats && <RechargeTrend data={rechargeStats.dailyTrend} />} />
        <StatCell label={tr("昨日充值")} value={rechargeStats ? currency(rechargeStats.yesterday) : '—'} />
        <StatCell label={tr("本月充值")} value={rechargeStats ? currency(rechargeStats.thisMonth) : '—'} chart={rechargeStats && <RechargeTrend data={rechargeStats.monthlyTrend} />} />
        <StatCell label={tr("上月充值")} value={rechargeStats ? currency(rechargeStats.lastMonth) : '—'} />
        <StatCell label={tr("今日总流量")} value={formatFlow(flowStats.todayTotal)} />
        <StatCell label={tr("昨日总流量")} value={formatFlow(flowStats.yesterdayTotal)} />
        <StatCell label={tr("总用户")} value={String(users.length)} />
        <StatCell
          label={
            <HelpTooltip
              icon={<InfoCircleOutlined className="w-4 h-4" />}
              content={tr("T：当前未完成作业量\nS：近一小时成功作业量")}
            >
              {tr("队列情况")}
            </HelpTooltip>
          }
          value={queueHealth ? `T: ${queuePending}, S: ${queueHealth.successLastHour}` : '—'}
          hint={queueHealth?.running === false ? tr("队列异常") : undefined}
          hintTone="danger"
        />
      </div>
    </section>
    <section className="grid grid-cols-1 gap-4 lg:grid-cols-2">
      <RankTable title={tr("今日用户流量排行")} rows={flowStats.todayUserRanking} kind="flow" />
      <RankTable title={tr("昨日用户流量排行")} rows={flowStats.yesterdayUserRanking} kind="flow" />
      <RankTable title={tr("今日节点流量排行")} rows={flowStats.todayNodeRanking} kind="node" />
      <RankTable title={tr("昨日节点流量排行")} rows={flowStats.yesterdayNodeRanking} kind="node" />
    </section>
  </div>;
}
