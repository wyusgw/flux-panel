import { StepNumberInput } from "@/components/step-number-input";
import { RowReorder, RowReorderHandle } from "@/components/row-reorder";
import { useState, useEffect, useRef } from "react";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Select, SelectItem } from "@/components/select";
import { Input } from "@heroui/input";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import { Table, TableBody, TableCell, TableColumn, TableHeader, TableRow } from "@heroui/table";
import toast from 'react-hot-toast';

import { EmptyState } from "@/components/empty-state";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { TipButton } from "@/components/tip-button";
import { EditIcon, DeleteIcon } from "@/components/icons";
import { InfoCircleFilled, QuestionCircleOutlined } from "@/components/ant-icons";
import { ToolbarAddIcon, ToolbarDeleteIcon } from "@/components/toolbar-icons";
import type { Selection } from "@react-types/shared";

interface GroupItem {
  id: number;
  name: string;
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
  loadNodes?: () => Promise<{ code: number; msg: string; data: Array<{ id: number; name: string }> }>;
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

export function SimpleGroupPage({ label, countLabel, countKey, help, api, loadNodes }: SimpleGroupPageProps) {
  const [loading, setLoading] = useState(true);
  const [groups, setGroups] = useState<GroupItem[]>([]);

  const [nodes, setNodes] = useState<Array<{ id: number; name: string }> | null>(null);
  const [nodeIds, setNodeIds] = useState<number[]>([]);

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
      const [res, options] = await Promise.all([api.list(), loadNodes?.()]);
      if (options) {
        setNodes(options.code === 0 ? options.data : null);
        if (options.code !== 0) toast.error(options.msg || "获取节点失败");
      }
      if (res.code === 0) {
        const loaded: GroupItem[] = res.data || [];
        setGroups([...loaded].sort((a, b) => (a.sort ?? 0) - (b.sort ?? 0) || a.id - b.id));
      } else {
        toast.error(res.msg || `获取${label}失败`);
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error('加载数据失败');
    } finally {
      setLoading(false);
    }
  };

  const groupText = (group: GroupItem) => `${group.name || ''} (#${group.id})`.trim();

  const validateForm = (): boolean => {
    const newErrors: { [key: string]: string } = {};
    const id = form.id.trim();
    if (!editing && id && (!/^[1-9]\d{0,9}$/.test(id) || Number(id) > 2147483647)) {
      newErrors.id = `${label} ID 必须是 1 至 2147483647 的整数`;
    }
    setErrors(newErrors);
    return Object.keys(newErrors).length === 0;
  };

  const handleAdd = () => {
    draftVersion.current++;
    setEditing(null);
    setNodeIds([]);
    setForm({ id: '', name: '' });
    setErrors({});
    setModalOpen(true);
  };

  const handleEdit = (group: GroupItem) => {
    draftVersion.current++;
    setEditing(group);
    setNodeIds(group.nodeIds ?? []);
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
        toast.success('删除成功');
        setDeleteModalOpen(false);
        loadData();
      } else {
        toast.error(res.msg || '删除失败');
      }
    } catch (error) {
      console.error('删除失败:', error);
      toast.error('删除失败');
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
        toast.success('删除成功');
        setBatchDeleteOpen(false);
        setSelectedKeys(new Set([]));
        loadData();
      } else {
        toast.error(res.msg || '删除失败');
      }
    } catch (error) {
      toast.error('删除失败');
    } finally {
      setBatchDeleteLoading(false);
    }
  };

  const handleSubmit = async () => {
    if (submitLoading || !validateForm()) return;
    const submittedDraft = draftVersion.current;

    setSubmitLoading(true);
    try {
      const fields = { name: form.name.trim(), ...(loadNodes && nodes ? { nodeIds } : {}) };
      let res;
      if (editing) {
        res = await api.update({ id: editing.id, ...fields });
      } else {
        const customId = form.id.trim();
        res = await api.create({ ...(customId ? { id: Number(customId) } : {}), ...fields });
      }

      if (res.code === 0) {
        toast.success(editing ? '修改成功' : '创建成功');
        if (submittedDraft === draftVersion.current) setModalOpen(false);
        loadData(false);
      } else {
        toast.error(res.msg || '操作失败');
      }
    } catch (error) {
      console.error('提交失败:', error);
      toast.error('操作失败');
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
        toast.error(res.msg || '排序保存失败');
      }
    } catch (error) {
      setGroups(groups);
      toast.error('排序保存失败');
    }
  };

  return (
    <div className="management-page p-3.5">
      <Card className="management-table-card w-full">
        <CardHeader className="min-h-14 flex-row items-center px-6 py-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground">{label}管理</h1>
        </CardHeader>
        <CardBody className="gap-3.5 p-6">
          <div className="flex flex-wrap items-center gap-3.5">
            <Button size="sm" variant="bordered" className="rounded-md px-[15px] shadow-sm" startContent={<ToolbarAddIcon />} onPress={handleAdd}>添加{label}</Button>
            <Button size="sm" variant="bordered" className="rounded-md px-[15px] shadow-sm" startContent={<QuestionCircleOutlined />} onPress={() => setHelpOpen(true)}>查看说明</Button>
            {api.batchRemove && selectedIds.length > 0 && (
              <Button size="sm" variant="bordered" startContent={<ToolbarDeleteIcon />} onPress={() => setBatchDeleteOpen(true)}>批量删除</Button>
            )}
          </div>
          <RowReorder items={groups} onMove={handleRowDrop}>
            <Table removeWrapper aria-label={`${label}列表`}
              selectionMode={api.batchRemove ? 'multiple' : 'none'}
              showSelectionCheckboxes={false}
              selectedKeys={selectedKeys}
              onSelectionChange={setSelectedKeys}
              classNames={{ base: "w-full", table: "w-full min-w-[600px] table-fixed", th: "management-table-heading px-4", td: "management-table-cell px-4" }}>
              <TableHeader>
                <TableColumn className="w-[15%]">排序</TableColumn>
                <TableColumn className="w-[23%]">{label} ID</TableColumn>
                <TableColumn className="w-[15%]">名称</TableColumn>
                <TableColumn className="w-[22%]">{countLabel}</TableColumn>
                <TableColumn>操作</TableColumn>
              </TableHeader>
              <TableBody emptyContent={<EmptyState loading={loading} />}>
                {loading ? [] : groups.map(group => (
                  <TableRow key={group.id}>
                    <TableCell><RowReorderHandle id={group.id} name={group.name} /></TableCell>
                    <TableCell>{group.id}</TableCell>
                    <TableCell className="font-medium">{group.name || `#${group.id}`}</TableCell>
                    <TableCell>{group[countKey] ?? 0}</TableCell>
                    <TableCell>
                      <div className="flex items-center gap-2">
                        <TipButton isIconOnly size="sm" variant="bordered" className="size-8 rounded-md shadow-sm" onPress={() => handleEdit(group)} title="编辑"><EditIcon /></TipButton>
                        <TipButton isIconOnly size="sm" variant="bordered" className="size-8 rounded-md shadow-sm" onPress={() => handleDelete(group)} title="删除"><DeleteIcon /></TipButton>
                      </div>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </RowReorder>
        </CardBody>
      </Card>

      <Modal isOpen={modalOpen} onOpenChange={setModalOpen} scrollBehavior="outside" placement="center" backdrop="opaque" hideCloseButton classNames={{ base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }}>
        <ModalContent>
          {(onClose) => (
            <>
              <ModalHeader>{editing ? `编辑${label} ${groupText(editing)}` : `添加${label}`}</ModalHeader>
              <ModalBody className="dialog-form gap-4 py-0">
                {!editing && (
                  <StepNumberInput labelPlacement="outside-top"
                    size="sm" autoComplete="off" inputMode="numeric" min={1} max={2147483647} step={1}
                    label={`${label} ID（留空自动生成）`}
                    placeholder="留空则自动生成"
                    value={form.id}
                    onValueChange={id => setForm(prev => ({ ...prev, id }))}
                    isInvalid={!!errors.id}
                    errorMessage={errors.id}
                    variant="bordered"
                  />
                )}
                <Input labelPlacement="outside-top"
                  size="sm" autoComplete="off"
                  label="名称"
                  placeholder="留空则显示分组 ID"
                  value={form.name}
                  onChange={(e) => setForm(prev => ({ ...prev, name: e.target.value }))}
                  variant="bordered"
                />
                {loadNodes && (
                  <Select label="节点" labelPlacement="outside-top" size="sm" variant="bordered"
                    placeholder={nodes ? "请选择节点（可多选）" : "无法加载节点"}
                    isDisabled={!nodes} selectionMode="multiple" selectedKeys={nodeIds.map(String)}
                    onSelectionChange={keys => setNodeIds(keys === "all" ? (nodes ?? []).map(node => node.id) : Array.from(keys, Number))}>
                    {(nodes ?? []).map(node => <SelectItem key={String(node.id)}>{node.name || `#${node.id}`}</SelectItem>)}
                  </Select>
                )}
              </ModalBody>
              <ModalFooter>
                <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>取消</Button>
                <Button size="sm" color="primary" className="dialog-btn" onPress={handleSubmit} isLoading={submitLoading}>{editing ? '保存修改' : '确定'}</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>

      <ConfirmDialog
        isOpen={batchDeleteOpen}
        onOpenChange={setBatchDeleteOpen}
        title={`删除${label}`}
        message={<>你确定要删除选中的 {selectedIds.length} 个{label}吗？</>}
        confirmText="确定"
        onConfirm={confirmBatchDelete}
        loading={batchDeleteLoading}
      />

      <ConfirmDialog
        isOpen={deleteModalOpen}
        onOpenChange={setDeleteModalOpen}
        title={`删除${label}`}
        message={<>你确定要删除{label} {groupToDelete ? groupText(groupToDelete) : ''} 吗？</>}
        confirmText="确定"
        onConfirm={confirmDelete}
        loading={deleteLoading}
      />

      <Modal isOpen={helpOpen} onOpenChange={setHelpOpen} size="lg" placement="center" backdrop="opaque" hideCloseButton classNames={{ base: "max-w-[600px]" }}>
        <ModalContent>
          {(onClose) => (
            <>
              <ModalHeader className="flex items-center gap-[11px]">
                <InfoCircleFilled className="w-[22px] h-[22px] flex-shrink-0 text-primary" />
                {label}说明
              </ModalHeader>
              <ModalBody className="py-0">
                <ol className="text-sm text-foreground space-y-[13px] leading-relaxed pl-[33px]">
                  {help.map((text, index) => <li key={index}>{index + 1}. {text}</li>)}
                </ol>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" color="primary" className="dialog-btn" onPress={onClose}>知道了</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>
    </div>
  );
}
