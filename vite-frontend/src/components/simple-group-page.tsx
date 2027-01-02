import { saveShortcut } from "@/utils/save-shortcut";
import { groupLabel, groupLabelWithId, type GroupLabelSource } from "@/utils/group-label";
import { tr } from "../i18n/index.ts";
import { CheckboxTable } from "@/components/checkbox-table";
import { StepNumberInput } from "@/components/step-number-input";
import { RowReorder, RowReorderHandle } from "@/components/row-reorder";
import { useState, useEffect, useRef } from "react";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Modal, ModalContent, ModalHeader, NoticeHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import { TableBody, TableCell, TableColumn, TableHeader, TableRow } from "@heroui/table";
import { showApiErrorToast } from "@/components/error-dialog";
import toast from 'react-hot-toast';

import { EmptyState } from "@/components/empty-state";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { TipButton } from "@/components/tip-button";
import { EditIcon, DeleteIcon } from "@/components/icons";
import { QuestionCircleOutlined } from "@/components/ant-icons";
import { ToolbarAddIcon, ToolbarDeleteIcon } from "@/components/toolbar-icons";
import type { Selection } from "@react-types/shared";

interface GroupItem extends GroupLabelSource {
  sort: number;
  [key: string]: any;
}

export interface SimpleGroupPageProps {
  label: string;
  /** 数量列的表头，如「用户数量」 */
  countLabel: string;
  /** 数量字段名，如 userCount */
  countKey: string;
  /** 「查看说明」弹窗里的说明，每条前面自动加编号 */
  help: string[];
  api: {
    list: () => Promise<any>;
    create: (data: any) => Promise<any>;
    update: (data: any) => Promise<any>;
    remove: (id: number) => Promise<any>;
    /** 批量删除；传了才显示勾选框和「批量删除」按钮 */
    batchRemove?: (ids: number[]) => Promise<any>;
    reorder: (groups: Array<{ id: number; sort: number }>) => Promise<any>;
  };
}

export function SimpleGroupPage({ label, countLabel, countKey, help, api }: SimpleGroupPageProps) {
  const [loading, setLoading] = useState(true);
  const [groups, setGroups] = useState<GroupItem[]>([]);


  const [modalOpen, setModalOpen] = useState(false);
  const draftVersion = useRef(0);
  const [helpOpen, setHelpOpen] = useState(false);
  const [deleteModalOpen, setDeleteModalOpen] = useState(false);
  const [editing, setEditing] = useState<GroupItem | null>(null);
  const [submitLoading, setSubmitLoading] = useState(false);
  const [deleteLoading, setDeleteLoading] = useState(false);
  const [groupToDelete, setGroupToDelete] = useState<GroupItem | null>(null);
  const [selectedKeys, setSelectedKeys] = useState<Selection>(new Set([]));
  const [batchDeleteOpen, setBatchDeleteOpen] = useState(false);
  const [batchDeleteLoading, setBatchDeleteLoading] = useState(false);

  const [form, setForm] = useState<{ id: string; name: string }>({ id: '', name: '' });
  const [errors, setErrors] = useState<{ [key: string]: string }>({});

  useEffect(() => {
    loadData();
  }, []);

  const loadData = async (showLoading = true) => {
    setLoading(showLoading);
    try {
      const res = await api.list();
      if (res.code === 0) {
        const loaded: GroupItem[] = res.data || [];
        setGroups([...loaded].sort((a, b) => (a.sort ?? 0) - (b.sort ?? 0) || a.id - b.id));
      } else {
        toast.error(res.msg ? tr(res.msg) : tr("获取{0}失败", label));
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error(tr("加载数据失败"));
    } finally {
      setLoading(false);
    }
  };

  const validateForm = (): boolean => {
    const newErrors: { [key: string]: string } = {};
    const id = form.id.trim();
    if (!editing && id && (!/^[1-9]\d{0,9}$/.test(id) || Number(id) > 2147483647)) {
      newErrors.id = tr("{0} ID 必须是 1 至 2147483647 的整数", label);
    }
    setErrors(newErrors);
    return Object.keys(newErrors).length === 0;
  };

  const handleAdd = () => {
    draftVersion.current++;
    setEditing(null);
    setForm({ id: '', name: '' });
    setErrors({});
    setModalOpen(true);
  };

  const handleEdit = (group: GroupItem) => {
    draftVersion.current++;
    setEditing(group);
    setForm({ id: String(group.id), name: group.name ?? '' });
    setErrors({});
    setModalOpen(true);
  };

  const handleDelete = (group: GroupItem) => {
    setGroupToDelete(group);
    setDeleteModalOpen(true);
  };

  const confirmDelete = async () => {
    if (!groupToDelete) return;

    setDeleteLoading(true);
    try {
      const res = await api.remove(groupToDelete.id);
      if (res.code === 0) {
        toast.success(tr("删除成功"));
        setDeleteModalOpen(false);
        loadData();
      } else {
        showApiErrorToast(res, tr("删除失败"));
      }
    } catch (error) {
      console.error('删除失败:', error);
      toast.error(tr("删除失败"));
    } finally {
      setDeleteLoading(false);
    }
  };

  // 勾选的分组（全选时为当前列表里的全部）
  const selectedIds = selectedKeys === 'all' ? groups.map(g => g.id) : Array.from(selectedKeys).map(Number).filter(id => groups.some(g => g.id === id));

  const confirmBatchDelete = async () => {
    if (!api.batchRemove || selectedIds.length === 0) return;
    setBatchDeleteLoading(true);
    try {
      const res = await api.batchRemove(selectedIds);
      if (res.code === 0) {
        toast.success(tr("删除成功"));
        setBatchDeleteOpen(false);
        setSelectedKeys(new Set([]));
        loadData();
      } else {
        showApiErrorToast(res, tr("删除失败"));
      }
    } catch (error) {
      toast.error(tr("删除失败"));
    } finally {
      setBatchDeleteLoading(false);
    }
  };

  const handleSubmit = async () => {
    if (submitLoading || !validateForm()) return;
    const submittedDraft = draftVersion.current;

    setSubmitLoading(true);
    try {
      const fields = { name: form.name.trim() };
      let res;
      if (editing) {
        res = await api.update({ id: editing.id, ...fields });
      } else {
        const customId = form.id.trim();
        res = await api.create({ ...(customId ? { id: Number(customId) } : {}), ...fields });
      }

      if (res.code === 0) {
        toast.success(editing ? tr("修改成功") : tr("创建成功"));
        if (submittedDraft === draftVersion.current) setModalOpen(false);
        loadData(false);
      } else {
        showApiErrorToast(res, tr("操作失败"));
      }
    } catch (error) {
      console.error('提交失败:', error);
      toast.error(tr("操作失败"));
    } finally {
      setSubmitLoading(false);
    }
  };

  const handleRowDrop = async (draggedId: number, targetId: number) => {
    if (draggedId === targetId) return;

    const fromIndex = groups.findIndex(g => g.id === draggedId);
    const toIndex = groups.findIndex(g => g.id === targetId);
    if (fromIndex === -1 || toIndex === -1) return;

    const reordered = [...groups];
    const [moved] = reordered.splice(fromIndex, 1);
    reordered.splice(toIndex, 0, moved);
    setGroups(reordered);

    try {
      const res = await api.reorder(reordered.map((g, index) => ({ id: g.id, sort: index })));
      if (res.code !== 0) {
        setGroups(groups);
        showApiErrorToast(res, tr("排序保存失败"));
      }
    } catch (error) {
      setGroups(groups);
      toast.error(tr("排序保存失败"));
    }
  };

  return (
    <div className="management-page p-3.5">
      <Card className="management-table-card w-full">
        <CardHeader className="min-h-14 flex-row items-center px-6 py-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground">{tr("{0}管理", label)}</h1>
        </CardHeader>
        <CardBody className="gap-3.5 p-6">
          <div className="flex flex-wrap items-center gap-3.5">
            <Button size="sm" variant="bordered" className="rounded-md px-[15px] shadow-sm" startContent={<ToolbarAddIcon />} onPress={handleAdd}>{tr("添加{0}", label)}</Button>
            <Button size="sm" variant="bordered" className="rounded-md px-[15px] shadow-sm" startContent={<QuestionCircleOutlined />} onPress={() => setHelpOpen(true)}>{tr("查看说明")}</Button>
            {api.batchRemove && selectedIds.length > 0 && (
              <Button size="sm" variant="bordered" startContent={<ToolbarDeleteIcon />} onPress={() => setBatchDeleteOpen(true)}>{tr("批量删除")}</Button>
            )}
          </div>
          <RowReorder items={groups} onMove={handleRowDrop}>
            <CheckboxTable removeWrapper aria-label={tr("{0}列表", label)}
              selectionMode={api.batchRemove ? 'multiple' : 'none'}
              showSelectionCheckboxes={!!api.batchRemove && groups.length > 0}
              selectedKeys={selectedKeys}
              onSelectionChange={setSelectedKeys}
              classNames={{ base: "w-full", table: `w-full min-w-[600px] table-fixed ${api.batchRemove && groups.length ? "management-table-selectable" : ""}`, th: "management-table-heading px-4", td: "management-table-cell px-4" }}>
              <TableHeader>
                <TableColumn className={groups.length ? "w-[15%]" : "w-[16.65%]"}>{tr("排序")}</TableColumn>
                <TableColumn className={groups.length ? "w-[23%]" : "w-[25.55%]"}>{label} ID</TableColumn>
                <TableColumn className={groups.length ? "w-[15%]" : "w-[16.65%]"}>{tr("名称")}</TableColumn>
                <TableColumn className={groups.length ? "w-[22%]" : "w-[24.45%]"}>{countLabel}</TableColumn>
                <TableColumn>{tr("操作")}</TableColumn>
              </TableHeader>
              <TableBody emptyContent={<EmptyState loading={loading} />}>
                {loading ? [] : groups.map(group => (
                  <TableRow key={group.id}>
                    <TableCell><RowReorderHandle id={group.id} name={groupLabel(group)} /></TableCell>
                    <TableCell>{group.id}</TableCell>
                    <TableCell className="font-medium">{groupLabel(group)}</TableCell>
                    <TableCell>{group[countKey] ?? 0}</TableCell>
                    <TableCell>
                      <div className="flex items-center gap-2">
                        <TipButton isIconOnly size="sm" variant="bordered" className="size-8 rounded-md shadow-sm" onPress={() => handleEdit(group)} title={tr("编辑")}><EditIcon /></TipButton>
                        <TipButton isIconOnly size="sm" variant="bordered" className="size-8 rounded-md shadow-sm" onPress={() => handleDelete(group)} title={tr("删除")}><DeleteIcon /></TipButton>
                      </div>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </CheckboxTable>
          </RowReorder>
        </CardBody>
      </Card>

      <Modal isOpen={modalOpen} onOpenChange={setModalOpen} scrollBehavior="outside" placement="center" backdrop="opaque" hideCloseButton classNames={{ base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }}>
        <ModalContent onKeyDownCapture={saveShortcut(editing ? handleSubmit : undefined, submitLoading)}>
          {(onClose) => (
            <>
              <ModalHeader>{editing ? tr("编辑{0} {1}", label, groupLabelWithId(editing)) : tr("添加{0}", label)}</ModalHeader>
              <ModalBody className="dialog-form gap-4 py-0">
                {!editing && (
                  <StepNumberInput labelPlacement="outside-top"
                    size="sm" autoComplete="off" inputMode="numeric" min={1} max={2147483647} step={1}
                    label={tr("{0} ID（留空自动生成）", label)}
                    placeholder={tr("留空则自动生成")}
                    value={form.id}
                    onValueChange={id => setForm(prev => ({ ...prev, id }))}
                    isInvalid={!!errors.id}
                    errorMessage={errors.id}
                    variant="bordered"
                  />
                )}
                <Input labelPlacement="outside-top"
                  size="sm" autoComplete="off"
                  label={tr("名称")}
                  placeholder={tr("留空则显示分组 ID")}
                  value={form.name}
                  onChange={(e) => setForm(prev => ({ ...prev, name: e.target.value }))}
                  variant="bordered"
                />
              </ModalBody>
              <ModalFooter>
                <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>{tr("取消")}</Button>
                <Button size="sm" color="primary" className="dialog-btn" aria-keyshortcuts={editing ? "Control+S Meta+S" : undefined} onPress={handleSubmit} isLoading={submitLoading}>{editing ? tr("保存") : tr("确定")}</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>

      <ConfirmDialog
        isOpen={batchDeleteOpen}
        onOpenChange={setBatchDeleteOpen}
        title={tr("删除{0}", label)}
        message={tr("你确定要删除选中的 {0} 个{1}吗？", selectedIds.length, label)}
        confirmText={tr("确定")}
        onConfirm={confirmBatchDelete}
        loading={batchDeleteLoading}
      />

      <ConfirmDialog
        isOpen={deleteModalOpen}
        onOpenChange={setDeleteModalOpen}
        title={tr("删除{0}", label)}
        message={tr("你确定要删除{0} {1}吗？", label, groupToDelete ? groupLabelWithId(groupToDelete) : '')}
        confirmText={tr("确定")}
        onConfirm={confirmDelete}
        loading={deleteLoading}
      />

      <Modal isOpen={helpOpen} onOpenChange={setHelpOpen} scrollBehavior="inside" placement="center" backdrop="opaque" hideCloseButton classNames={{ base: "notice-dialog", body: "notice-body" }}>
        <ModalContent>
          {(onClose) => (
            <>
              <NoticeHeader>{tr("{0}说明", label)}</NoticeHeader>
              <ModalBody className="py-0">
                <ol className="space-y-3">
                  {help.map((text, index) => <li key={index}>{index + 1}. {text}</li>)}
                </ol>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" color="primary" className="dialog-btn" onPress={onClose}>{tr("知道了")}</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>
    </div>
  );
}
