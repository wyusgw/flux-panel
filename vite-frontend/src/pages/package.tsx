import { groupLabel, groupLabelWithId, type GroupLabelSource } from "@/utils/group-label";
import { saveShortcut } from "@/utils/save-shortcut";
import { tr } from "../i18n/index.ts";
import { CheckboxTable } from "@/components/checkbox-table";
import { StepNumberInput } from "@/components/step-number-input";
import { daysInMonth } from "@/utils/time";
import { fitsMoneyColumn } from "@/utils/money";
import { RowReorder, RowReorderHandle } from "@/components/row-reorder";
import { TipButton } from "@/components/tip-button";
import { Collapse } from "@/components/collapse";
import { useState, useEffect, useRef } from "react";
import { ToolbarAddIcon, ToolbarDeleteIcon } from "@/components/toolbar-icons";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Input, Textarea } from "@heroui/input";
import { Select, SelectItem } from "@/components/select";
import { Switch } from "@heroui/switch";
import { Checkbox } from "@heroui/checkbox";
import { UploadOutlined } from "@/components/ant-icons";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import { TableBody, TableCell, TableColumn, TableHeader, TableRow } from "@heroui/table";
import toast from 'react-hot-toast';
import type { Selection } from "@react-types/shared";

import { PACKAGE_TYPE_OPTIONS, packageDurationUnit, DURATION_TYPE_TIPS, isDurationType, effectivePackageType, packageTypeLabel, packageDurationLabel } from "@/utils/package-type";
import { EmptyState } from "@/components/empty-state";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { showApiFailure } from "@/components/error-dialog";
import { EditIcon, DeleteIcon } from "@/components/icons";
import { HelpTooltip } from "@/components/help-tooltip";
import { resetDayOptions, ResetTimeSelect } from "@/components/reset-schedule-select";
import { FieldLabel } from "@/components/form-field";
import {
  createPackagePlan,
  getPackagePlanList,
  updatePackagePlan,
  deletePackagePlan,
  pushPackagePlanUpdate,
  batchDeletePackagePlans,
  reorderPackagePlans,
  getNodeGroupList,
  getUserGroupList
} from "@/api";

interface PackagePlanItem {
  id: number;
  name: string;
  description?: string | null;
  type: string;
  groupId: number;
  groupIds?: number[];
  nodeGroupIds?: number[];
  traffic: number;
  durationDays: number;
  maxRules: number;
  price: number;
  hidden: number;
  sort: number;
  userSpeedLimit: number;
  userIpLimit?: number;
  userConnLimit?: number;
  flowResetTime?: number;
  flowResetClock?: string;
}

interface PackagePlanForm {
  id?: number;
  name: string;
  description: string;
  type: string;
  groupIds: number[];
  nodeGroupIds: number[];
  traffic: string;
  durationDays: number;
  maxRules: number | null;
  price: number | null;
  hidden: number;
  userSpeedLimit: number | null;
  userIpLimit: number | null;
  userConnLimit: number | null;
  // 流量重置日：-1 沿用用户当前设置，0 不重置，1-31 每月第几日；用户购买/续费套餐时写入用户
  flowResetTime: number;
  flowResetClock: string;
}

const ZERO_TRAFFIC = '0.00';

const DEFAULT_FORM: PackagePlanForm = {
  name: '',
  description: '',
  type: '',
  groupIds: [],
  nodeGroupIds: [],
  traffic: ZERO_TRAFFIC,
  durationDays: 1,
  maxRules: null,
  price: null,
  hidden: 0,
  userSpeedLimit: 0,
  userIpLimit: null,
  userConnLimit: null,
  flowResetTime: -1,
  flowResetClock: '00:00'
};

const formatFlowReset = (day?: number, clock?: string) => {
  if (day === undefined || day === null || day < 0) return tr("沿用用户设置");
  if (day === 0) return tr("不重置");
  return tr("每月 {0} 日{1}", day, clock && clock !== '00:00' ? ` ${clock}` : '');
};

export default function PackagePlanPage() {
  const [loading, setLoading] = useState(true);
  const [plans, setPlans] = useState<PackagePlanItem[]>([]);
  const [nodeGroups, setNodeGroups] = useState<GroupLabelSource[]>([]);
  const [groups, setGroups] = useState<GroupLabelSource[]>([]);

  const [modalOpen, setModalOpen] = useState(false);
  const draftVersion = useRef(0);
  const [deleteModalOpen, setDeleteModalOpen] = useState(false);
  const [isEdit, setIsEdit] = useState(false);
  const [savingDraft, setSavingDraft] = useState<number | null>(null);
  const submitLoading = savingDraft !== null;
  const [deleteLoading, setDeleteLoading] = useState(false);
  const [planToDelete, setPlanToDelete] = useState<PackagePlanItem | null>(null);

  const [form, setForm] = useState<PackagePlanForm>(DEFAULT_FORM);
  const [showAdvanced, setShowAdvanced] = useState(false);
  const [customReset, setCustomReset] = useState(false);
  const lastResetDay = daysInMonth();
  const showCustomReset = customReset || (form.flowResetTime > 0 &&
    (form.flowResetTime > lastResetDay || form.flowResetClock !== '00:00'));
  const [errors, setErrors] = useState<{ [key: string]: string }>({});

  const [selectedKeys, setSelectedKeys] = useState<Selection>(new Set());
  const [batchDeleteModalOpen, setBatchDeleteModalOpen] = useState(false);
  const [batchDeleteLoading, setBatchDeleteLoading] = useState(false);

  useEffect(() => {
    loadData();
  }, []);

  const loadData = async (showLoading = true) => {
    setLoading(showLoading);
    try {
      const [plansRes, groupsRes, nodeGroupsRes] = await Promise.all([
        getPackagePlanList(),
        getUserGroupList(),
        getNodeGroupList()
      ]);

      if (plansRes.code === 0) {
        setPlans(plansRes.data || []);
      } else {
        showApiFailure(tr("获取套餐"), plansRes);
      }

      if (nodeGroupsRes.code === 0) {
        setNodeGroups(nodeGroupsRes.data || []);
      } else {
        showApiFailure(tr("获取节点组"), nodeGroupsRes);
      }

      if (groupsRes.code === 0) {
        setGroups(groupsRes.data || []);
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      showApiFailure(tr("加载数据"), null);
    } finally {
      setLoading(false);
    }
  };

  const groupName = (groupId: number) => groupLabel(groups.find(g => g.id === groupId) ?? { id: groupId });

  // 校验不通过时不把输入框标红，而是弹出失败提示框（与服务端返回失败时的样式一致，标题带 400）；
  // 按表单从上到下的顺序，一次只提示第一项
  const validateForm = (): boolean => {
    const messages: string[] = [];
    if (!form.name.trim()) messages.push(tr("请输入套餐名称"));
    if (!fitsMoneyColumn(form.price ?? 0)) messages.push(tr("价格最多 8 位整数、2 位小数"));
    if ((form.price ?? 0) < 0) messages.push(tr("价格不能小于 0"));
    if (!form.type) messages.push(tr("请选择套餐类型"));
    if (isDurationType(form.type) && !(form.durationDays >= 1)) messages.push(tr("时长倍数至少为 1"));
    const traffic = Number(form.traffic);
    if (!Number.isFinite(traffic) || Math.round(traffic * 100) / 100 !== traffic) messages.push(tr("可用流量最多支持两位小数"));
    if (traffic < 0) messages.push(tr("流量不能小于 0"));
    if (form.type === 'traffic_stack' && !(traffic > 0)) messages.push(tr("可叠加流量包的流量必须大于 0"));
    if (form.type !== 'traffic_stack') {
      if (form.maxRules !== null && form.maxRules < 0) messages.push(tr("最大规则数不能小于 0"));
      if (form.userSpeedLimit !== null && form.userSpeedLimit < 0) messages.push(tr("用户限速不能小于 0"));
      if ([form.userIpLimit, form.userConnLimit].some(value =>
        value !== null && (!Number.isInteger(value) || value < 0 || value > 2147483647))) {
        messages.push(tr("IP 和连接数限制须为 0 到 2147483647 之间的整数"));
      }
    }
    setErrors({});
    if (messages.length > 0) {
      showApiFailure(isEdit ? tr("套餐更新") : tr("套餐创建"), { code: 400, msg: messages[0] });
      return false;
    }
    return true;
  };

  const handleAdd = () => {
    draftVersion.current++;
    setIsEdit(false);
    setForm(DEFAULT_FORM);
    setShowAdvanced(false);
    setCustomReset(false);
    setErrors({});
    setModalOpen(true);
  };

  const handleEdit = (plan: PackagePlanItem) => {
    draftVersion.current++;
    setIsEdit(true);
    setShowAdvanced(!!plan.nodeGroupIds?.length || (plan.flowResetTime ?? -1) >= 0);
    setForm({
      id: plan.id,
      name: plan.name,
      description: plan.description ?? '',
      // 旧数据 normal 按有效天数换算成日付 / 不限时流量包；不限时流量包没有时长倍数，切到月付 / 日付时默认 1
      type: effectivePackageType(plan.type, plan.durationDays),
      groupIds: plan.groupIds ?? [plan.groupId],
      nodeGroupIds: plan.nodeGroupIds ?? [],
      traffic: plan.traffic > 0 ? plan.traffic.toFixed(2) : ZERO_TRAFFIC,
      durationDays: plan.durationDays > 0 ? plan.durationDays : 1,
      maxRules: plan.maxRules ?? 0,
      price: plan.price,
      hidden: plan.hidden,
      userSpeedLimit: plan.userSpeedLimit ?? 0,
      userIpLimit: plan.userIpLimit || null,
      userConnLimit: plan.userConnLimit || null,
      flowResetTime: plan.flowResetTime ?? -1,
      flowResetClock: plan.flowResetClock || '00:00'
    });
    setCustomReset(false);
    setErrors({});
    setModalOpen(true);
  };

  // 推送套餐更新：把套餐的属性推送给持有此套餐的用户，勾选要推送的项
  const [pushTarget, setPushTarget] = useState<PackagePlanItem | null>(null);
  const [pushOptions, setPushOptions] = useState({ flow: false, group: false, rules: false, limits: false });
  const [pushLoading, setPushLoading] = useState(false);

  const handlePush = (plan: PackagePlanItem) => {
    setPushTarget(plan);
    setPushOptions({ flow: false, group: false, rules: false, limits: false });
  };

  const confirmPush = async () => {
    if (!pushTarget) return;
    if (!pushOptions.flow && !pushOptions.group && !pushOptions.rules && !pushOptions.limits) {
      showApiFailure(tr("套餐推送"), { code: 400, msg: tr("请选择要推送的内容") });
      return;
    }
    setPushLoading(true);
    try {
      const res = await pushPackagePlanUpdate({ id: pushTarget.id, ...pushOptions });
      if (res.code === 0) {
        const limitsOnly = pushOptions.limits && !pushOptions.flow && !pushOptions.group && !pushOptions.rules;
        if (res.data <= 0) {
          toast.success(tr("没有持有此套餐的用户"));
        } else if (limitsOnly) {
          toast.success(tr("已安排 {0} 个用户的限速和连接限制同步", res.data));
        } else {
          toast.success(tr("已推送给 {0} 个用户", res.data));
        }
        setPushTarget(null);
      } else {
        showApiFailure(tr("套餐推送"), res);
      }
    } catch (error) {
      console.error('推送失败:', error);
      showApiFailure(tr("套餐推送"), null);
    } finally {
      setPushLoading(false);
    }
  };

  const handleDelete = (plan: PackagePlanItem) => {
    setPlanToDelete(plan);
    setDeleteModalOpen(true);
  };

  const confirmDelete = async () => {
    if (!planToDelete) return;

    setDeleteLoading(true);
    try {
      const res = await deletePackagePlan(planToDelete.id);
      if (res.code === 0) {
        toast.success(tr("删除成功"));
        setDeleteModalOpen(false);
        setPlans(current => current.filter(plan => plan.id !== planToDelete.id));
        setSelectedKeys(current => {
          if (current === 'all') return current;
          const remaining = new Set(current);
          remaining.delete(String(planToDelete.id));
          remaining.delete(planToDelete.id);
          return remaining;
        });
        loadData();
      } else {
        showApiFailure(tr("套餐删除"), res);
      }
    } catch (error) {
      console.error('删除失败:', error);
      showApiFailure(tr("套餐删除"), null);
    } finally {
      setDeleteLoading(false);
    }
  };

  const handleSubmit = async () => {
    if (submitLoading || !validateForm()) return;
    const submittedDraft = draftVersion.current;

    setSavingDraft(submittedDraft);
    try {
      const data = {
        ...form,
        traffic: Number(form.traffic),
        price: form.price ?? 0,
        maxRules: form.maxRules ?? 0,
        userSpeedLimit: form.userSpeedLimit ?? 0,
        userIpLimit: form.type === 'traffic_stack' ? 0 : form.userIpLimit ?? 0,
        userConnLimit: form.type === 'traffic_stack' ? 0 : form.userConnLimit ?? 0,
      };
      const res = isEdit ? await updatePackagePlan(data) : await createPackagePlan(data);

      if (res.code === 0) {
        toast.success(isEdit ? tr("修改成功") : tr("创建成功"));
        if (submittedDraft === draftVersion.current) setModalOpen(false);
        loadData(false);
      } else {
        showApiFailure(isEdit ? tr("套餐更新") : tr("套餐创建"), res);
      }
    } catch (error) {
      console.error('提交失败:', error);
      showApiFailure(isEdit ? tr("套餐更新") : tr("套餐创建"), null);
    } finally {
      setSavingDraft(null);
    }
  };

  const handleRowDrop = async (draggedId: number, targetId: number) => {
    if (draggedId === targetId) return;

    const fromIndex = plans.findIndex(p => p.id === draggedId);
    const toIndex = plans.findIndex(p => p.id === targetId);
    if (fromIndex === -1 || toIndex === -1) return;

    const reordered = [...plans];
    const [moved] = reordered.splice(fromIndex, 1);
    reordered.splice(toIndex, 0, moved);
    setPlans(reordered);

    try {
      const res = await reorderPackagePlans(reordered.map((p, index) => ({ id: p.id, sort: index })));
      if (res.code !== 0) {
        setPlans(plans);
        showApiFailure(tr("排序保存"), res);
      }
    } catch (error) {
      setPlans(plans);
      showApiFailure(tr("排序保存"), null);
    }
  };

  const selectedIds = plans.filter(plan =>
    selectedKeys === 'all' || selectedKeys.has(String(plan.id)) || selectedKeys.has(plan.id)
  ).map(plan => plan.id);

  const handleBatchDelete = async () => {
    setBatchDeleteLoading(true);
    try {
      const res = await batchDeletePackagePlans(selectedIds);
      if (res.code === 0) {
        toast.success(tr("删除成功"));
        setBatchDeleteModalOpen(false);
        setSelectedKeys(new Set([]));
        loadData();
      } else {
        showApiFailure(tr("套餐删除"), res);
      }
    } catch (error) {
      showApiFailure(tr("套餐删除"), null);
    } finally {
      setBatchDeleteLoading(false);
    }
  };

  return (
    <div className="management-page px-4 lg:px-6 py-5 lg:py-6">
      <Card className="management-table-card w-full">
        <CardHeader className="flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground">{tr("套餐管理")}</h1>
        </CardHeader>
        <CardBody className="p-6 gap-3.5">
          <div className="flex flex-wrap items-center gap-3.5">
            {selectedIds.length > 0 && <Button size="sm" variant="bordered" startContent={<ToolbarDeleteIcon />} onPress={() => setBatchDeleteModalOpen(true)}>{tr("批量删除")}</Button>}
            <Button size="sm" variant="bordered" startContent={<ToolbarAddIcon />} onPress={handleAdd}>{tr("添加套餐")}</Button>
          </div>
          <RowReorder items={plans} onMove={handleRowDrop}>
            <CheckboxTable removeWrapper aria-label={tr("套餐列表")} selectionMode="multiple" showSelectionCheckboxes={plans.length > 0} selectedKeys={selectedKeys} onSelectionChange={setSelectedKeys} classNames={{ base: "w-full", table: plans.length ? "w-full management-table-selectable" : "w-full plan-empty-table", th: "management-table-heading", td: "management-table-cell" }}>
              <TableHeader>
                {[
                  <TableColumn key="sort" className={plans.length ? "w-16" : ""}>{tr("排序")}</TableColumn>,
                  <TableColumn key="name">{tr("名称")}</TableColumn>,
                  <TableColumn key="type">{tr("类型")}</TableColumn>,
                  <TableColumn key="group">{tr("分配用户组")}</TableColumn>,
                  <TableColumn key="flow">{tr("可用流量")}</TableColumn>,
                  ...(plans.length ? [<TableColumn key="duration">{tr("时长")}</TableColumn>] : []),
                  <TableColumn key="rules">{tr("规则数")}</TableColumn>,
                  ...(plans.length ? [
                    <TableColumn key="speed">{tr("用户限速")}</TableColumn>,
                    <TableColumn key="reset">{tr("流量重置")}</TableColumn>,
                  ] : []),
                  <TableColumn key="price">{tr("价格")}</TableColumn>,
                  <TableColumn key="hidden">{tr("隐藏")}</TableColumn>,
                  <TableColumn key="actions">{tr("操作")}</TableColumn>,
                ]}
              </TableHeader>
              <TableBody emptyContent={<EmptyState loading={loading} />}>
                {loading ? [] : plans.map(plan => (
                  <TableRow key={plan.id}>
                    <TableCell><RowReorderHandle id={plan.id} name={plan.name} /></TableCell>
                    <TableCell className="font-medium">{tr("{0}（#{1}）", plan.name, plan.id)}</TableCell>
                    <TableCell>{plan.type === 'monthly' && plan.durationDays > 0
                      ? tr("{0}月付", plan.durationDays)
                      : packageTypeLabel(plan.type, plan.durationDays)}</TableCell>
                    <TableCell>{(plan.groupIds ?? [plan.groupId]).map(groupName).join(tr("、")) || tr("不分配")}</TableCell>
                    <TableCell>{plan.traffic > 0 ? `${plan.traffic.toFixed(2)} GiB` : tr("不限流量")}</TableCell>
                    <TableCell>{packageDurationLabel(plan.type, plan.durationDays)}</TableCell>
                    <TableCell>{plan.maxRules ?? 0}</TableCell>
                    <TableCell>{plan.userSpeedLimit > 0 ? `${plan.userSpeedLimit} Mbps` : tr("不限速")}</TableCell>
                    <TableCell>{formatFlowReset(plan.flowResetTime, plan.flowResetClock)}</TableCell>
                    <TableCell>{plan.price > 0 ? tr("{0} 元", plan.price) : tr("免费")}</TableCell>
                    <TableCell>{plan.hidden === 1 ? tr("是") : tr("否")}</TableCell>
                    <TableCell>
                      <div className="flex justify-end items-center gap-1">
                        <TipButton isIconOnly size="sm" variant="flat" onPress={() => handleEdit(plan)} title={tr("编辑")}><EditIcon /></TipButton>
                        {/* 可叠加流量包不作为用户的套餐，没有可推送的用户 */}
                        <TipButton isIconOnly size="sm" variant="flat" onPress={() => handlePush(plan)} title={tr("推送更新")} isDisabled={effectivePackageType(plan.type, plan.durationDays) === 'traffic_stack'}><UploadOutlined /></TipButton>
                        <TipButton isIconOnly size="sm" variant="flat" color="danger" onPress={() => handleDelete(plan)} title={tr("删除")}><DeleteIcon /></TipButton>
                      </div>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </CheckboxTable>
          </RowReorder>
          </CardBody>
      </Card>

      {/* 添加 / 编辑套餐：与其它对话框一致的紧凑样式，单位以附加框显示在输入框右侧 */}
      <Modal isOpen={modalOpen} onOpenChange={setModalOpen} scrollBehavior="outside" backdrop="opaque" placement="center" hideCloseButton classNames={{ base: "package-plan-dialog my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }}>
        <ModalContent onKeyDownCapture={saveShortcut(isEdit ? handleSubmit : undefined, submitLoading)}>
          {(onClose) => (
            <>
              <ModalHeader>{isEdit ? tr("编辑套餐") : tr("添加套餐")}</ModalHeader>
              <ModalBody className="py-0">
                <div className="dialog-form package-plan-form flex flex-col gap-4" ref={element => {
                  if (element) element.inert = savingDraft === draftVersion.current;
                }}>
                  <Input labelPlacement="outside-top"
                    size="sm" autoComplete="off"
                    label={tr("名称")}
                    value={form.name}
                    onChange={(e) => setForm(prev => ({ ...prev, name: e.target.value }))}
                    isInvalid={!!errors.name}
                    errorMessage={errors.name}
                    variant="bordered"
                  />

                  <div className="-mt-0.5 flex items-center justify-between">
                    <span className="text-sm font-semibold text-foreground" title={tr("隐藏后该套餐不会出现在商城列表中，仍可通过兑换码兑换")}>
                      {tr("隐藏")}
                    </span>
                    <Switch
                      size="sm"
                      aria-label={tr("隐藏")}
                      classNames={{
                        base: 'm-0 shrink-0 p-0',
                        wrapper: 'settings-switch-track m-0',
                        thumb: 'settings-switch-thumb',
                      }}
                      isSelected={form.hidden === 1}
                      onValueChange={(checked) => setForm(prev => ({ ...prev, hidden: checked ? 1 : 0 }))}
                    />
                  </div>

                  <StepNumberInput labelPlacement="outside-top"
                    size="sm" autoComplete="off"
                    label={tr("价格")} title={tr("套餐价格，0 为免费")}
                    aria-label={tr("价格")} min={0} max={99999999.99} step={0.01} unit={tr("元")}
                    value={form.price?.toString() ?? ''}
                    onValueChange={value => setForm(prev => ({ ...prev, price: value === '' ? null : Number(value) }))}
                    isInvalid={!!errors.price}
                    errorMessage={errors.price}
                    variant="bordered"
                  />

                  <div>
                    <Select labelPlacement="outside-top"
                      size="sm"
                      className="package-type-select"
                      label={<HelpTooltip content={tr("不限时流量包：覆盖用户组、流量、规则数并清零已用流量，不限时间\n不限时流量包（可叠加）：只把流量加到用户当前的流量额度上，其它不变\n日付 / 周付：按时长倍数顺延天数（周付每倍 7 天）\n月付 / 半年付 / 一年付：按时长倍数顺延自然月（每倍 1 / 6 / 12 个月）")}>{tr("类型")}</HelpTooltip>}
                      selectedKeys={form.type ? [form.type] : []}
                      onSelectionChange={(keys) => {
                        const value = Array.from(keys)[0] as string;
                        if (value) setForm(prev => ({ ...prev, type: value }));
                      }}
                      isInvalid={!!errors.type}
                      errorMessage={errors.type}
                      variant="bordered"
                    >
                      {PACKAGE_TYPE_OPTIONS.map(option => (
                        <SelectItem key={option.key}>{option.label}</SelectItem>
                      ))}
                    </Select>

                    <Collapse isOpen={!form.type || isDurationType(form.type)}>
                      <div className="pt-4">
                        <StepNumberInput labelPlacement="outside-top"
                          size="sm" autoComplete="off"
                          label={<HelpTooltip content={form.type ? tr("{0}，从当前到期时间与现在中较晚的一个开始", DURATION_TYPE_TIPS[form.type as keyof typeof DURATION_TYPE_TIPS] ?? '') : tr("时长倍数至少为 1")}>{tr("时长倍数")}</HelpTooltip>}
                          aria-label={tr("时长倍数")} min={1} step={1}
                          unit={packageDurationUnit(form.type, form.durationDays)}
                          value={form.durationDays.toString()}
                          onValueChange={value => setForm(prev => ({ ...prev, durationDays: parseInt(value, 10) || 0 }))}
                          isInvalid={!!errors.durationDays}
                          errorMessage={errors.durationDays}
                          variant="bordered"
                        />
                      </div>
                    </Collapse>
                  </div>

                  <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact />, disallowEmptySelection: false }}
                    size="sm"
                    className="package-user-group-select"
                    label={<HelpTooltip content={tr("购买后分配所选用户组，留空则沿用用户当前的组别")}>{tr("分配用户组 ID")}</HelpTooltip>}
                    selectionMode="multiple"
                    placeholder={tr("留空不分配用户组")}
                    renderValue={items => items.map(item => item.key).join(tr("、"))}
                    selectedKeys={form.groupIds.map(String)}
                    onSelectionChange={(keys) => {
                      const groupIds = keys === "all" ? groups.map(group => group.id) : Array.from(keys, Number);
                      setForm(prev => ({ ...prev, groupIds }));
                    }}
                    isInvalid={!!errors.groupIds}
                    errorMessage={errors.groupIds}
                    variant="bordered"
                  >
                    {groups.map((group) => (
                      <SelectItem key={String(group.id)}>{groupLabelWithId(group)}</SelectItem>
                    ))}
                  </Select>

                  <div>
                    <StepNumberInput labelPlacement="outside-top"
                      size="sm" autoComplete="off"
                      label={tr("流量")} title={tr("购买后套餐的可用流量，0 为不限流量")}
                      aria-label={tr("流量")} min={0} step={0.01} unit="GiB"
                      value={form.traffic}
                      onFocus={event => { if (event.target.value === ZERO_TRAFFIC) event.target.select(); }}
                      onBlur={() => {
                        setForm(prev => ({
                          ...prev,
                          traffic: prev.traffic === '' ? ZERO_TRAFFIC : Number(prev.traffic).toFixed(2),
                        }));
                      }}
                      onValueChange={value => setForm(prev => ({
                        ...prev, traffic: value !== '' && Number(value) <= 0 ? ZERO_TRAFFIC : value,
                      }))}
                      isInvalid={!!errors.traffic}
                      errorMessage={errors.traffic}
                      variant="bordered"
                    />

                    {/* 可叠加流量包只加流量，规则数、限速、流量重置不生效，不显示 */}
                    <Collapse isOpen={form.type !== 'traffic_stack'}>
                      <div className="space-y-4 pt-4">
                        <StepNumberInput labelPlacement="outside-top"
                          size="sm" autoComplete="off"
                          label={tr("最大规则数")} title={tr("购买后可创建的最大转发规则数，留空或填 0 时不设上限")}
                          aria-label={tr("最大规则数")} min={0} step={1} unit={tr("条", form.maxRules)}
                          value={form.maxRules?.toString() ?? ''}
                          onValueChange={value => setForm(prev => ({ ...prev, maxRules: value === '' ? null : parseInt(value, 10) || 0 }))}
                          isInvalid={!!errors.maxRules}
                          errorMessage={errors.maxRules}
                          variant="bordered"
                        />

                        <StepNumberInput labelPlacement="outside-top"
                          size="sm" autoComplete="off"
                          label={<HelpTooltip content={tr("该套餐用户的限速，留空或填 0 表示不限速，不同转发规则的限速可叠加")}>{tr("用户限速")}</HelpTooltip>}
                          aria-label={tr("用户限速")} min={0} step={1} unit="Mbps"
                          placeholder="0"
                          value={form.userSpeedLimit?.toString() ?? ''}
                          onValueChange={value => setForm(prev => ({ ...prev, userSpeedLimit: value === '' ? null : parseInt(value, 10) || 0 }))}
                          isInvalid={!!errors.userSpeedLimit}
                          errorMessage={errors.userSpeedLimit}
                          variant="bordered"
                        />

                        {([
                          ['userIpLimit', tr("用户 IP 限制"), tr("每条转发规则中单个 IP 的最大并发连接数。留空或填 0 不限制，与规则设置取较小的非零值。")],
                          ['userConnLimit', tr("用户连接数限制"), tr("每条转发规则的最大并发连接总数。留空或填 0 不限制，与规则设置取较小的非零值。")],
                        ] as const).map(([key, label, tip]) => (
                          <StepNumberInput
                            key={key} min={0} max={2147483647} step={1}
                            labelPlacement="outside-top" size="sm" variant="bordered" autoComplete="off"
                            aria-label={label} label={<HelpTooltip content={tip}>{label}</HelpTooltip>}
                            value={form[key]?.toString() ?? ''}
                            onValueChange={value => setForm(prev => ({ ...prev, [key]: value === '' ? null : Number(value) }))}
                          />
                        ))}
                      </div>
                    </Collapse>
                  </div>

                  <div>
                    <Textarea labelPlacement="outside-top" size="sm" variant="bordered"
                      label={tr("说明")} disableAutosize rows={1} maxLength={1000}
                      classNames={{
                        inputWrapper: 'p-0',
                        input: 'min-h-[calc(2rem-2px)] resize-y px-3 py-[5px] text-sm leading-5',
                      }}
                      value={form.description}
                      onValueChange={description => setForm(prev => ({ ...prev, description }))}
                    />
                    <Collapse id="plan-advanced" isOpen={showAdvanced}>
                      <Select labelPlacement="outside-top" size="sm" variant="bordered" className="mt-4"
                        label={tr("节点组")} placeholder={tr("留空不限制")}
                        listboxProps={{ emptyContent: <EmptyState compact /> }}
                        selectionMode="multiple"
                        renderValue={items => items.map(item => item.key).join(tr("、"))}
                        selectedKeys={form.nodeGroupIds.map(String)}
                        onSelectionChange={(keys) => {
                          const nodeGroupIds = keys === "all" ? nodeGroups.map(group => group.id) : Array.from(keys, Number);
                          setForm(prev => ({ ...prev, nodeGroupIds }));
                        }}
                      >
                        {nodeGroups.map(group => (
                          <SelectItem key={String(group.id)}>{groupLabelWithId(group)}</SelectItem>
                        ))}
                      </Select>

                      <Collapse isOpen={form.type !== 'traffic_stack'}>
                        <div className="pt-4">
                          <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                            size="sm"
                            label={<HelpTooltip content={tr("用户购买或续费该套餐时，会把这里的流量重置设置写入该用户；选择「沿用用户设置」则不修改用户原有的重置设置")}>{tr("流量重置")}</HelpTooltip>}
                            selectedKeys={[showCustomReset ? 'custom' : form.flowResetTime < 0 ? 'inherit' : form.flowResetTime.toString()]}
                            onSelectionChange={(keys) => {
                              const value = Array.from(keys)[0] as string;
                              if (!value) return;
                              if (value === 'custom') {
                                // 选择「自定义」：沿用当前已选的重置日（原先是「沿用」或「不重置」则默认每月 1 日）
                                setCustomReset(true);
                                setForm(prev => ({ ...prev, flowResetTime: prev.flowResetTime > 0 ? prev.flowResetTime : 1 }));
                              } else {
                                // 选择固定的每月几号、「不重置」或「沿用用户设置」：重置时刻恢复为默认 0 点
                                setCustomReset(false);
                                setForm(prev => ({ ...prev, flowResetTime: value === 'inherit' ? -1 : Number(value), flowResetClock: '00:00' }));
                              }
                            }}
                            variant="bordered"
                          >
                            {[
                              { key: 'inherit', label: tr("沿用用户设置") },
                              { key: '0', label: tr("不重置") },
                              { key: 'custom', label: tr("自定义") },
                              ...Array.from({ length: lastResetDay }, (_, i) => ({ key: String(i + 1), label: tr("每月{0}号", i + 1) })),
                            ].map(option => <SelectItem key={option.key}>{option.label}</SelectItem>)}
                          </Select>
                          <Collapse isOpen={showCustomReset}>
                            <div className="grid grid-cols-[minmax(0,1fr)_minmax(0,2fr)] items-start gap-2 pt-3">
                              <div className="min-w-0">
                                <FieldLabel>{tr("重置日期")}</FieldLabel>
                                <Select
                                  aria-label={tr("重置日期")}
                                  size="sm"
                                  variant="bordered"
                                  selectedKeys={form.flowResetTime > 0 ? [String(form.flowResetTime)] : []}
                                  disallowEmptySelection
                                  onSelectionChange={keys => {
                                    const day = Array.from(keys)[0];
                                    if (day) setForm(prev => ({ ...prev, flowResetTime: Number(day) }));
                                  }}
                                >
                                  {resetDayOptions.map(day => <SelectItem key={day.value}>{day.label}</SelectItem>)}
                                </Select>
                              </div>
                              <div className="min-w-0">
                                <FieldLabel>{tr("重置时间")}</FieldLabel>
                                <ResetTimeSelect
                                  label={tr("重置时间")}
                                  value={form.flowResetClock}
                                  onChange={value => setForm(prev => ({ ...prev, flowResetClock: value }))}
                                />
                              </div>
                            </div>
                          </Collapse>
                        </div>
                      </Collapse>
                    </Collapse>
                  </div>
                </div>
              </ModalBody>
              <ModalFooter>
                <button type="button"
                  className="mr-auto inline-flex h-8 cursor-pointer items-center gap-2 px-1 text-sm shadow-none outline-0! enabled:hover:text-primary focus-visible:not-hover:underline disabled:opacity-50"
                  aria-expanded={showAdvanced} aria-controls="plan-advanced" disabled={submitLoading}
                  onClick={() => setShowAdvanced(open => !open)}>
                  {tr("高级设置")}
                  <span aria-hidden="true">{showAdvanced ? '−' : '+'}</span>
                </button>
                <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>{tr("取消")}</Button>
                <Button size="sm" color="primary" className="dialog-btn" aria-keyshortcuts={isEdit ? "Control+S Meta+S" : undefined} onPress={handleSubmit} isLoading={submitLoading}>{isEdit ? tr("保存") : tr("确定")}</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>

      <ConfirmDialog
        isOpen={deleteModalOpen}
        onOpenChange={setDeleteModalOpen}
        title={tr("删除套餐")}
        message={<>{tr("你确定要删除套餐")} {planToDelete?.name} (#{planToDelete?.id}{tr(") 吗？")}</>}
        confirmText={tr("确定")}
        onConfirm={confirmDelete}
        loading={deleteLoading}
      />

      <ConfirmDialog
        isOpen={pushTarget !== null}
        onOpenChange={(open) => { if (!open) setPushTarget(null); }}
        title={pushTarget ? tr("推送套餐更新: {0} (#{1})", pushTarget.name, pushTarget.id) : tr("推送套餐更新")}
        message={(
          <>
            <p>{tr("将套餐的以下属性，推送给持有此套餐的用户？")}</p>
            <div className="flex flex-col gap-3 pt-2">
              <Checkbox size="sm" isSelected={pushOptions.flow} onValueChange={(v) => setPushOptions(prev => ({ ...prev, flow: v }))}>{tr("更新可用流量")}</Checkbox>
              <Checkbox size="sm" isSelected={pushOptions.group} onValueChange={(v) => setPushOptions(prev => ({ ...prev, group: v }))}>{tr("更新用户组")}</Checkbox>
              <Checkbox size="sm" isSelected={pushOptions.rules} onValueChange={(v) => setPushOptions(prev => ({ ...prev, rules: v }))}>{tr("更新最大规则数")}</Checkbox>
              <Checkbox size="sm" isSelected={pushOptions.limits} onValueChange={(v) => setPushOptions(prev => ({ ...prev, limits: v }))}>{tr("更新限速和连接限制")}</Checkbox>
            </div>
          </>
        )}
        onConfirm={confirmPush}
        loading={pushLoading}
      />

      <ConfirmDialog
        isOpen={batchDeleteModalOpen}
        onOpenChange={setBatchDeleteModalOpen}
        title={tr("删除套餐")}
        message={<>{tr("你确定要删除选中的")} {selectedIds.length} {tr("个套餐吗？", selectedIds.length)}</>}
        confirmText={tr("确定")}
        onConfirm={handleBatchDelete}
        loading={batchDeleteLoading}
      />
    </div>
  );
}
