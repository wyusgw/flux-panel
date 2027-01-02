import { locale, tr } from "../i18n/index.ts";
import { CheckboxTable } from "@/components/checkbox-table";
import { fitsMoneyColumn } from "@/utils/money";
import { useState, useEffect, useMemo, useRef } from "react";
import { Collapse } from "@/components/collapse";
import { ToolbarAddIcon, ToolbarDeleteIcon } from "@/components/toolbar-icons";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Textarea } from "@heroui/input";
import { Select, SelectItem } from "@/components/select";
import {
  TableHeader,
  TableColumn,
  TableBody,
  TableRow,
  TableCell
} from "@heroui/table";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import type { SortDescriptor } from "@heroui/table";
import { nextSort, SortCarets } from "@/components/table-sort";
import { TablePagination } from "@/components/table-pagination";
import { HEADER_TABLE_CLASS_NAMES } from "@/components/table-header-filter";
import { showApiErrorToast, isEditForbidden, showEditForbidden } from "@/components/error-dialog";
import toast from 'react-hot-toast';

import { EmptyState } from "@/components/empty-state";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { HelpTooltip } from "@/components/help-tooltip";
import { copyText } from "@/utils/clipboard";
import {
  batchCreateRedeemCodes,
  getRedeemCodeList,
  deleteRedeemCode,
  getPackagePlanList
} from "@/api";

type RedeemType = 'discount' | 'package' | 'balance';

interface RedeemCodeItem {
  id: number;
  code: string;
  type: RedeemType;
  packageId: number | null;
  packageName: string | null;
  discountRatio: number | null;
  amount: number | null;
  usesRemaining: number;
}

interface PackagePlanItem {
  id: number;
  name: string;
}

interface BatchForm {
  type: RedeemType;
  packageId: number | null;
  discountRatio: number;
  amount: string;
  usesRemaining: number;
  codesText: string;
}

const DEFAULT_FORM: BatchForm = {
  type: 'discount',
  packageId: null,
  discountRatio: 100,
  amount: '',
  usesRemaining: 1,
  codesText: ''
};

const TYPE_OPTIONS: { key: RedeemType; label: string }[] = [
  { key: 'discount', label: tr("折扣兑换（按比例购买套餐）") },
  { key: 'package', label: tr("兑换套餐（免费获得套餐）") },
  { key: 'balance', label: tr("兑换余额（直接到账钱包）") }
];

const packageLabel = (item: RedeemCodeItem) => {
  if (item.type === 'balance') return tr("兑换余额 · {0} 元", item.amount ?? 0);
  return `${item.packageName || tr("未知套餐")} (#${item.packageId})${item.type === 'package' ? tr(" · 免费") : ''}`;
};

const columns = [
  { key: 'id', label: tr("序号") },
  { key: 'code', label: tr("代码") },
  { key: 'package', label: tr("套餐") },
  { key: 'discountRatio', label: tr("折扣比例") },
  { key: 'usesRemaining', label: tr("剩余次数") },
];

const collator = new Intl.Collator(locale, { numeric: true });

const generateRedeemCode = () => {
  const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  const bytes = crypto.getRandomValues(new Uint8Array(20));
  return Array.from(bytes, byte => alphabet[byte % alphabet.length]).join('');
};

export default function RedeemCodePage() {
  const [loading, setLoading] = useState(true);
  const [codes, setCodes] = useState<RedeemCodeItem[]>([]);
  const [plans, setPlans] = useState<PackagePlanItem[]>([]);

  const [modalOpen, setModalOpen] = useState(false);
  const draftVersion = useRef(0);
  const [savingDraft, setSavingDraft] = useState<number | null>(null);
  const submitLoading = savingDraft !== null;
  const [deleteModalOpen, setDeleteModalOpen] = useState(false);
  const [selectedKeys, setSelectedKeys] = useState(new Set<string>());
  const [sort, setSort] = useState<SortDescriptor>();
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  const [deleteLoading, setDeleteLoading] = useState(false);

  const [form, setForm] = useState<BatchForm>(DEFAULT_FORM);
  const [errors, setErrors] = useState<{ [key: string]: string }>({});

  useEffect(() => {
    loadData();
  }, []);

  const loadData = async (showLoading = true) => {
    setLoading(showLoading);
    try {
      const [codesRes, plansRes] = await Promise.all([
        getRedeemCodeList(),
        getPackagePlanList()
      ]);

      if (codesRes.code === 0) {
        const items = codesRes.data || [];
        setCodes(items);
        setSelectedKeys(new Set());
        setPage(current => Math.min(current, Math.max(1, Math.ceil(items.length / pageSize))));
      } else {
        toast.error(tr(codesRes.msg || "获取兑换码失败"));
      }

      if (plansRes.code === 0) {
        setPlans(plansRes.data || []);
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error(tr("加载数据失败"));
    } finally {
      setLoading(false);
    }
  };

  const handleAdd = () => {
    draftVersion.current++;
    setForm(DEFAULT_FORM);
    setErrors({});
    setModalOpen(true);
  };

  const validateForm = (): boolean => {
    const newErrors: { [key: string]: string } = {};
    if (form.type === 'discount' || form.type === 'package') {
      if (!form.packageId) newErrors.packageId = tr("请选择套餐");
      if (form.type === 'discount' && (form.discountRatio < 1 || form.discountRatio > 100)) {
        newErrors.discountRatio = tr("折扣比例需在1-100之间");
      }
    } else {
      const amountNum = Number(form.amount);
      if (form.amount === '' || Number.isNaN(amountNum) || amountNum <= 0) {
        newErrors.amount = tr("请填写正确的到账金额");
      } else if (!fitsMoneyColumn(amountNum)) {
        newErrors.amount = tr("到账金额最多 8 位整数、2 位小数");
      }
    }
    if (form.usesRemaining < 1) newErrors.usesRemaining = tr("可用次数至少为1");
    const longLine = form.codesText.split('\n').findIndex(line => Array.from(line.trim()).length > 100);
    if (longLine >= 0) newErrors.codesText = tr("第 {0} 行的代码超过 100 个字符", longLine + 1);
    setErrors(newErrors);
    return Object.keys(newErrors).length === 0;
  };

  const handleSubmit = async () => {
    if (submitLoading || !validateForm()) return;
    const submittedDraft = draftVersion.current;

    const codesList = form.codesText
      .split('\n')
      .map(c => c.trim())
      .filter(c => c);

    setSavingDraft(submittedDraft);
    try {
      const res = await batchCreateRedeemCodes({
        type: form.type,
        packageId: form.type === 'balance' ? null : form.packageId,
        discountRatio: form.type === 'discount' ? form.discountRatio : undefined,
        amount: form.type === 'balance' ? Number(form.amount) : undefined,
        usesRemaining: form.usesRemaining,
        codes: codesList.length ? codesList : [generateRedeemCode()]
      });
      if (res.code === 0) {
        toast.success(tr("创建成功"));
        if (!codesList.length) {
          setSort(undefined);
          changePage(1);
        }
        if (submittedDraft === draftVersion.current) setModalOpen(false);
        loadData(false);
      } else {
        showApiErrorToast(res, tr("创建失败"));
      }
    } catch (error) {
      toast.error(tr("创建失败"));
    } finally {
      setSavingDraft(null);
    }
  };

  const handleCopy = async (code: string) => {
    const success = await copyText(code);
    if (success) {
      toast.success(tr("已复制"));
    } else {
      toast.error(tr("复制失败"));
    }
  };

  const pageItems = useMemo(() => {
    const sorted = sort ? [...codes].sort((a, b) => {
      let result: number;
      switch (sort.column) {
        case 'code': result = collator.compare(a.code, b.code); break;
        case 'package': result = collator.compare(packageLabel(a), packageLabel(b)); break;
        case 'discountRatio': result = (a.discountRatio ?? -1) - (b.discountRatio ?? -1); break;
        case 'usesRemaining': result = a.usesRemaining - b.usesRemaining; break;
        default: result = a.id - b.id;
      }
      return sort.direction === 'ascending' ? result : -result;
    }) : codes;
    const start = (page - 1) * pageSize;
    return sorted.slice(start, start + pageSize);
  }, [codes, sort, page, pageSize]);

  const changePage = (value: number) => {
    setPage(value);
    setSelectedKeys(new Set());
  };

  const selected = pageItems.filter(item => selectedKeys.has(String(item.id)));

  const confirmDelete = async () => {
    if (!selected.length || deleteLoading) return;
    setDeleteLoading(true);
    try {
      const deleted = new Set<number>();
      let editForbidden = false;
      for (const item of selected) {
        try {
          const res = await deleteRedeemCode(item.id);
          if (res.code === 0) deleted.add(item.id);
          else if (isEditForbidden(res)) editForbidden = true;
        } catch {
          // 保留失败项，继续处理其余已选兑换码。
        }
      }
      const failed = selected.filter(item => !deleted.has(item.id));
      const remaining = codes.filter(item => !deleted.has(item.id));
      setCodes(remaining);
      setSelectedKeys(new Set(failed.map(item => String(item.id))));
      setPage(Math.min(page, Math.max(1, Math.ceil(remaining.length / pageSize))));
      setDeleteModalOpen(false);
      if (failed.length) {
        const summary = tr("已删除 {0} 个，{1} 个删除失败", deleted.size, failed.length);
        if (editForbidden) showEditForbidden(summary);
        else toast.error(summary);
      } else toast.success(tr("删除成功"));
    } finally {
      setDeleteLoading(false);
    }
  };

  return (
    <div className="management-page px-4 lg:px-6 py-5 lg:py-6">
      <Card className="management-table-card w-full">
        <CardHeader className="flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground">{tr("兑换码管理")}</h1>
        </CardHeader>
        <CardBody className="p-6 space-y-3.5">
          <div className="flex flex-wrap items-center gap-3.5">
            <Button size="sm" variant="bordered" startContent={<ToolbarAddIcon />} onPress={handleAdd}>{tr("批量添加兑换码")}</Button>
            <Button size="sm" variant="bordered" startContent={<ToolbarDeleteIcon />} isDisabled={!selected.length} onPress={() => setDeleteModalOpen(true)}>
              {tr("删除选中")}
            </Button>
          </div>
          <div>
            <div className="settings-table-scroll border-b border-default-100">
              <CheckboxTable
                removeWrapper
                aria-label={tr("兑换码列表")}
                selectionMode="multiple"
                selectedKeys={selectedKeys}
                onSelectionChange={keys => setSelectedKeys(new Set(
                  keys === 'all' ? pageItems.map(item => String(item.id)) : Array.from(keys, String)
                ))}
                sortDescriptor={sort}
                onSortChange={next => {
                  setSort(nextSort(sort, next));
                  changePage(1);
                }}
                classNames={{
                  ...HEADER_TABLE_CLASS_NAMES,
                  table: "w-full min-w-[700px] management-table-selectable redeemcode-table",
                  td: "management-table-cell !h-[55px]",
                }}
              >
                <TableHeader columns={columns}>
                  {column => (
                    <TableColumn key={column.key} allowsSorting>
                      <span className="flex items-center justify-between gap-3">
                        {column.label}
                        <SortCarets direction={sort?.column === column.key ? sort.direction : undefined} />
                      </span>
                    </TableColumn>
                  )}
                </TableHeader>
                <TableBody items={loading ? [] : pageItems} emptyContent={<EmptyState loading={loading} />}>
                  {item => (
                    <TableRow key={String(item.id)} textValue={item.code}>
                      <TableCell>{item.id}</TableCell>
                      <TableCell>
                        <button
                          type="button"
                          className="max-w-xs whitespace-normal break-all text-left hover:text-primary not-focus-visible:outline-none!"
                          title={tr("点击复制")}
                          onClick={() => handleCopy(item.code)}
                        >
                          {item.code}
                        </button>
                      </TableCell>
                      <TableCell>{packageLabel(item)}</TableCell>
                      <TableCell>{item.type === 'discount' ? item.discountRatio : '—'}</TableCell>
                      <TableCell>{item.usesRemaining}</TableCell>
                    </TableRow>
                  )}
                </TableBody>
              </CheckboxTable>
            </div>
            <TablePagination
              total={codes.length}
              page={page}
              pageSize={pageSize}
              onPageChange={changePage}
              onPageSizeChange={size => {
                setPageSize(size);
                changePage(1);
              }}
            />
          </div>
        </CardBody>
      </Card>

      <Modal isOpen={modalOpen} onOpenChange={setModalOpen} classNames={{ base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }} scrollBehavior="outside" backdrop="opaque" placement="center" hideCloseButton>
        <ModalContent>
          {(onClose) => (
            <>
              <ModalHeader>
                <h2 className="text-base font-semibold">{tr("批量添加兑换码")}</h2>
              </ModalHeader>
              <ModalBody className="py-0">
                <div className="dialog-form flex flex-col gap-4" ref={element => {
                  if (element) element.inert = savingDraft === draftVersion.current;
                }}>
                  <div>
                    <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                      size="sm"
                      label={tr("兑换类型")}
                      selectedKeys={[form.type]}
                      onSelectionChange={(keys) => {
                        const selectedKey = Array.from(keys)[0] as RedeemType;
                        if (selectedKey) setForm(prev => ({ ...prev, type: selectedKey }));
                      }}
                      variant="bordered"
                      disallowEmptySelection
                    >
                      {TYPE_OPTIONS.map(opt => (
                        <SelectItem key={opt.key}>{opt.label}</SelectItem>
                      ))}
                    </Select>

                    <Collapse isOpen={form.type !== 'balance'} contentClassName="pt-3">
                      <Select labelPlacement="outside-top" listboxProps={{ emptyContent: <EmptyState compact /> }}
                        size="sm"
                        label={tr("套餐")}
                        placeholder={tr("请选择兑换码对应的套餐")}
                        selectedKeys={form.packageId ? [form.packageId.toString()] : []}
                        onSelectionChange={(keys) => {
                          const selectedKey = Array.from(keys)[0] as string;
                          setForm(prev => ({ ...prev, packageId: selectedKey ? parseInt(selectedKey) : null }));
                        }}
                        isInvalid={!!errors.packageId}
                        errorMessage={errors.packageId}
                        variant="bordered"
                      >
                        {plans.map(plan => (
                          <SelectItem key={plan.id.toString()}>{plan.name}</SelectItem>
                        ))}
                      </Select>
                    </Collapse>

                    <Collapse isOpen={form.type === 'discount'} contentClassName="pt-3">
                      <Input labelPlacement="outside-top" autoComplete="off"
                        size="sm"
                        label={<HelpTooltip content={tr("兑换后按该比例支付套餐原价，如 80 表示支付原价的 80%（8折）")}>{tr("折扣比例")}</HelpTooltip>}
                        type="number"
                        value={form.discountRatio.toString()}
                        onChange={(e) => setForm(prev => ({ ...prev, discountRatio: parseInt(e.target.value) || 0 }))}
                        isInvalid={!!errors.discountRatio}
                        errorMessage={errors.discountRatio}
                        variant="bordered"
                        endContent={<span className="px-2 py-0.5 -mr-1 rounded-md bg-default-100 dark:bg-default-50/10 text-default-500 text-xs font-medium">%</span>}
                      />
                    </Collapse>

                    <Collapse isOpen={form.type === 'package'} contentClassName="pt-1">
                      <p className="text-xs text-default-500">{tr("兑换后直接免费获得所选套餐，不扣减钱包余额。")}</p>
                    </Collapse>

                    <Collapse isOpen={form.type === 'balance'} contentClassName="pt-3">
                      <Input labelPlacement="outside-top" autoComplete="off"
                        size="sm"
                        label={<HelpTooltip content={tr("兑换后直接为用户钱包余额加值该金额")}>{tr("到账金额")}</HelpTooltip>}
                        type="number"
                        value={form.amount}
                        onChange={(e) => setForm(prev => ({ ...prev, amount: e.target.value }))}
                        isInvalid={!!errors.amount}
                        errorMessage={errors.amount}
                        variant="bordered"
                        endContent={<span className="px-2 py-0.5 -mr-1 rounded-md bg-default-100 dark:bg-default-50/10 text-default-500 text-xs font-medium">{tr("元")}</span>}
                      />
                    </Collapse>
                  </div>

                  <Input labelPlacement="outside-top" autoComplete="off"
                    size="sm"
                    label={<HelpTooltip content={tr("每个兑换代码可被使用的次数")}>{tr("可用次数")}</HelpTooltip>}
                    type="number"
                    value={form.usesRemaining.toString()}
                    onChange={(e) => setForm(prev => ({ ...prev, usesRemaining: parseInt(e.target.value) || 0 }))}
                    isInvalid={!!errors.usesRemaining}
                    errorMessage={errors.usesRemaining}
                    variant="bordered"
                  />

                  <Textarea labelPlacement="outside-top" autoComplete="off"
                    size="sm"
                    label={tr("兑换代码")}
                    placeholder={tr("留空自动生成一个兑换码，手动输入时每行一个")}
                    value={form.codesText}
                    onChange={(e) => setForm(prev => ({ ...prev, codesText: e.target.value }))}
                    isInvalid={!!errors.codesText}
                    errorMessage={errors.codesText}
                    variant="bordered"
                    disableAutosize
                    rows={4}
                    classNames={{ inputWrapper: 'p-0', input: 'h-24 min-h-8 resize-y px-2 py-1' }}
                  />
                </div>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>{tr("取消")}</Button>
                <Button size="sm" color="primary" className="dialog-btn" onPress={handleSubmit} isLoading={submitLoading}>
                  {tr("创建")}
                </Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>

      <ConfirmDialog
        isOpen={deleteModalOpen}
        onOpenChange={open => { if (!deleteLoading) setDeleteModalOpen(open); }}
        title={tr("删除兑换码")}
        message={selected.length === 1
          ? <>{tr("你确定要删除兑换码")} {selected[0].code} (#{selected[0].id}{tr(") 吗？")}</>
          : <>{tr("你确定要删除选中的")} {selected.length} {tr("个兑换码吗？", selected.length)}</>}
        confirmText={tr("确定")}
        onConfirm={confirmDelete}
        loading={deleteLoading}
      />
    </div>
  );
}
