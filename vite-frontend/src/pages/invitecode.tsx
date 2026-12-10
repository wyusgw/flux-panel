import { useState, useEffect, useRef } from "react";
import { ToolbarAddIcon } from "@/components/toolbar-icons";
import { Card, CardBody, CardHeader } from "@heroui/card";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Textarea } from "@heroui/input";
import {
  Table,
  TableHeader,
  TableColumn,
  TableBody,
  TableRow,
  TableCell
} from "@heroui/table";
import { Modal, ModalContent, ModalHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import { Chip } from "@heroui/chip";
import { Spinner } from "@heroui/spinner";
import toast from 'react-hot-toast';

import { EmptyState } from "@/components/empty-state";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { HelpTooltip } from "@/components/help-tooltip";
import { copyText } from "@/utils/clipboard";
import {
  batchCreateInviteCodes,
  getInviteCodeList,
  deleteInviteCode
} from "@/api";
import RefreshButton from "@/components/refresh-button";

interface InviteCodeItem {
  id: number;
  status: number;
  inviterId?: number;
  code: string;
  usesRemaining: number;
}

interface BatchForm {
  inviterId: string;
  usesRemaining: number;
  codesText: string;
}

const DEFAULT_FORM: BatchForm = {
  inviterId: '',
  usesRemaining: 1,
  codesText: ''
};

export default function InviteCodePage() {
  const [loading, setLoading] = useState(true);
  const [codes, setCodes] = useState<InviteCodeItem[]>([]);

  const [modalOpen, setModalOpen] = useState(false);
  const draftVersion = useRef(0);
  const [savingDraft, setSavingDraft] = useState<number | null>(null);
  const submitLoading = savingDraft !== null;
  const [deleteModalOpen, setDeleteModalOpen] = useState(false);
  const [codeToDelete, setCodeToDelete] = useState<InviteCodeItem | null>(null);
  const [deleteLoading, setDeleteLoading] = useState(false);

  const [form, setForm] = useState<BatchForm>(DEFAULT_FORM);
  const [errors, setErrors] = useState<{ [key: string]: string }>({});

  useEffect(() => {
    loadData();
  }, []);

  const loadData = async (showLoading = true) => {
    setLoading(showLoading);
    try {
      const res = await getInviteCodeList();
      if (res.code === 0) {
        setCodes(res.data || []);
      } else {
        toast.error(res.msg || '获取邀请码失败');
      }
    } catch (error) {
      console.error('加载数据失败:', error);
      toast.error('加载数据失败');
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
    if (form.inviterId && (!/^[1-9]\d*$/.test(form.inviterId) || !Number.isSafeInteger(Number(form.inviterId)))) newErrors.inviterId = '请输入有效的邀请人 ID';
    if (form.usesRemaining < 1) newErrors.usesRemaining = '可用次数至少为1';
    if (!form.codesText.trim()) newErrors.codesText = '请输入邀请代码';
    const longLine = form.codesText.split('\n').findIndex(line => Array.from(line.trim()).length > 100);
    if (longLine >= 0) newErrors.codesText = `第 ${longLine + 1} 行的代码超过 100 个字符`;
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
      const res = await batchCreateInviteCodes({
        usesRemaining: form.usesRemaining,
        inviterId: form.inviterId ? Number(form.inviterId) : undefined,
        codes: codesList
      });
      if (res.code === 0) {
        toast.success('创建成功');
        if (submittedDraft === draftVersion.current) setModalOpen(false);
        loadData(false);
      } else {
        toast.error(res.msg || '创建失败');
      }
    } catch (error) {
      toast.error('创建失败');
    } finally {
      setSavingDraft(null);
    }
  };

  const handleCopy = async (code: string) => {
    const success = await copyText(code);
    if (success) {
      toast.success('已复制');
    } else {
      toast.error('复制失败');
    }
  };

  const handleDelete = (code: InviteCodeItem) => {
    setCodeToDelete(code);
    setDeleteModalOpen(true);
  };

  const confirmDelete = async () => {
    if (!codeToDelete) return;
    setDeleteLoading(true);
    try {
      const res = await deleteInviteCode(codeToDelete.id);
      if (res.code === 0) {
        toast.success('删除成功');
        setDeleteModalOpen(false);
        loadData();
      } else {
        toast.error(res.msg || '删除失败');
      }
    } catch (error) {
      toast.error('删除失败');
    } finally {
      setDeleteLoading(false);
    }
  };

  if (loading) {
    return (
      <div className="flex items-center justify-center h-64">
        <div className="flex items-center gap-3">
          <Spinner size="sm" />
          <span className="text-default-600">正在加载...</span>
        </div>
      </div>
    );
  }

  return (
    <div className="management-page px-4 lg:px-6 py-5 lg:py-6">
      <Card className="management-table-card max-w-[1600px] mx-auto">
        <CardHeader className="flex-row items-center justify-between gap-4 p-4 border-b border-default-100">
          <h1 className="text-base font-semibold text-foreground"><HelpTooltip content="配合「站点设置 → 邀请设置 → 邀请注册策略」使用：设为「可选填写」或「仅邀请码注册」后，这里生成的代码才会在注册页生效">邀请码管理</HelpTooltip></h1>
        </CardHeader>
        <CardBody className="p-4 space-y-3">
          <div className="flex flex-wrap items-center gap-3.5">
            <Button size="sm" variant="bordered" startContent={<ToolbarAddIcon />} onPress={handleAdd}>批量添加邀请码</Button>
            <RefreshButton onRefresh={() => loadData(false)} />
          </div>
          <div>
          <div className="settings-table-scroll">
            <Table removeWrapper aria-label="邀请码列表" classNames={{ base: "w-full", table: "w-full min-w-[500px] table-fixed", th: "management-table-heading", td: "management-table-cell" }}>
              <TableHeader>
                <TableColumn>代码</TableColumn>
                <TableColumn className="w-32">邀请人 ID</TableColumn>
                <TableColumn className="w-32">剩余次数</TableColumn>
                <TableColumn align="end" className="w-28 text-right">操作</TableColumn>
              </TableHeader>
              <TableBody items={codes} emptyContent={<EmptyState />}>
                {(code: InviteCodeItem) => (
                  <TableRow key={code.id}>
                    <TableCell>
                      <button type="button"
                        className="font-mono text-xs cursor-pointer hover:text-primary"
                        title="点击复制"
                        onClick={() => handleCopy(code.code)}
                      >
                        {code.code}
                      </button>
                    </TableCell>
                    <TableCell>
                      {code.inviterId ?? '—'}
                    </TableCell>
                    <TableCell>
                      <Chip color={code.status === 1 && code.usesRemaining > 0 ? 'success' : 'default'} size="sm" variant="light">
                        {code.status === 1 ? code.usesRemaining : '已停用'}
                      </Chip>
                    </TableCell>
                    <TableCell>
                      <div className="flex justify-end gap-2">
                        <Button size="sm" variant="flat" color="danger" onPress={() => handleDelete(code)}>删除</Button>
                      </div>
                    </TableCell>
                  </TableRow>
                )}
              </TableBody>
            </Table>
          </div>
        </div>
          </CardBody>
      </Card>

      <Modal isOpen={modalOpen} onOpenChange={setModalOpen} classNames={{ base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }} scrollBehavior="outside" backdrop="opaque" placement="center" hideCloseButton>
        <ModalContent>
          {(onClose) => (
            <>
              <ModalHeader>
                <h2 className="text-base font-semibold">批量添加邀请码</h2>
              </ModalHeader>
              <ModalBody className="py-0">
                <div className="dialog-form flex flex-col gap-4" ref={element => {
                  if (element) element.inert = savingDraft === draftVersion.current;
                }}>
                  <Input labelPlacement="outside-top" autoComplete="off"
                    size="sm"
                    label={<HelpTooltip content="每个邀请代码可被使用的次数">可用次数</HelpTooltip>}
                    type="number"
                    value={form.usesRemaining.toString()}
                    onChange={(e) => setForm(prev => ({ ...prev, usesRemaining: parseInt(e.target.value) || 0 }))}
                    isInvalid={!!errors.usesRemaining}
                    errorMessage={errors.usesRemaining}
                    variant="bordered"
                  />

                  <Input size="sm" variant="bordered" labelPlacement="outside-top"
                    label="邀请人用户 ID（选填）" description="留空时仅用于注册，不产生返佣。"
                    value={form.inviterId} onValueChange={inviterId => setForm(prev => ({ ...prev, inviterId }))}
                    isInvalid={!!errors.inviterId} errorMessage={errors.inviterId} />
                  <Textarea labelPlacement="outside-top" autoComplete="off"
                    size="sm"
                    label="邀请代码"
                    placeholder="一行一个，空行会被忽略"
                    value={form.codesText}
                    onChange={(e) => setForm(prev => ({ ...prev, codesText: e.target.value }))}
                    isInvalid={!!errors.codesText}
                    errorMessage={errors.codesText}
                    variant="bordered"
                    minRows={4}
                    maxRows={10}
                  />
                </div>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" variant="bordered" className="dialog-btn" onPress={onClose}>取消</Button>
                <Button size="sm" color="primary" className="dialog-btn" onPress={handleSubmit} isLoading={submitLoading}>
                  创建
                </Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>

      <ConfirmDialog
        isOpen={deleteModalOpen}
        onOpenChange={setDeleteModalOpen}
        title="删除邀请码"
        message={<>你确定要删除邀请码 {codeToDelete?.code} (#{codeToDelete?.id}) 吗？</>}
        confirmText="确定"
        onConfirm={confirmDelete}
        loading={deleteLoading}
      />
    </div>
  );
}
