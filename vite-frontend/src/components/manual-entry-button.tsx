import { useState } from "react";
import { Button } from "@heroui/button";
import { Textarea } from "@heroui/input";
import toast from "react-hot-toast";
import { createInviteRecord, createManualOrder, previewInviteRecord, previewManualOrder, type EntryPreview } from "@/api";
import { Modal, ModalContent, ModalHeader, NoticeHeader, ModalBody, ModalFooter } from "@/components/draggable-modal";
import { StepNumberInput } from "@/components/step-number-input";
import { ToolbarAddIcon } from "@/components/toolbar-icons";
import { fitsMoneyColumn } from "@/utils/money";

interface ManualEntryProps {
  account: "wallet" | "commission";
  loading: boolean;
  onSaved: () => Promise<void>;
}

const blankForm = { userId: "", info: "", amount: "" };

export function ManualEntryButton({ account, loading, onSaved }: ManualEntryProps) {
  const wallet = account === "wallet";
  const balanceLabel = wallet ? "钱包余额" : "佣金";
  const [manualOpen, setManualOpen] = useState(false);
  const [form, setForm] = useState(blankForm);
  const [errors, setErrors] = useState<Partial<typeof blankForm>>({});
  const [preview, setPreview] = useState<EntryPreview | null>(null);
  const [saving, setSaving] = useState(false);

  const submit = async () => {
    if (saving) return;
    const userId = Number(form.userId);
    const info = form.info.trim();
    const amount = Number(form.amount);
    const invalid: Partial<typeof blankForm> = {};
    if (!/^\d+$/.test(form.userId) || !Number.isSafeInteger(userId) || userId < 1) invalid.userId = "请填写有效的用户 ID";
    if (!form.amount.trim() || !fitsMoneyColumn(amount)) invalid.amount = "请填写金额，最多 8 位整数、2 位小数";
    else if (amount === 0) invalid.amount = "记账金额不能为零";
    setErrors(invalid);
    if (Object.keys(invalid).length) return;

    setSaving(true);
    try {
      if (!preview) {
        const previewEntry = wallet ? previewManualOrder : previewInviteRecord;
        const res = await previewEntry({ userId, info, amount });
        if (res.code !== 0) return toast.error(res.msg || `获取${balanceLabel}失败`);
        if (wallet && !res.data.requestId) return toast.error("钱包预览无效，请重试");
        setPreview(res.data);
        return;
      }
      if (Number(preview.after) < 0) return;
      const entry = { userId, info, amount, expectedBalance: preview.before };
      const res = wallet
        ? await createManualOrder({ ...entry, requestId: preview.requestId! })
        : await createInviteRecord(entry);
      if (res.deliveryUnknown) return toast.error("记账结果未确认，请核对记录后再试");
      setPreview(null);
      if (res.code !== 0) return toast.error(res.msg || "记账失败");
      setManualOpen(false);
      toast.success("记账成功");
      await onSaved();
    } finally {
      setSaving(false);
    }
  };

  return (
    <>
      <Button size="sm" variant="bordered" startContent={<ToolbarAddIcon />} isDisabled={loading}
        onPress={() => { setForm(blankForm); setErrors({}); setManualOpen(true); }}>手动记账</Button>
      <Modal isOpen={manualOpen} onOpenChange={open => {
        if (saving) return;
        if (!open && preview) setPreview(null);
        else setManualOpen(open);
      }}
        classNames={preview
          ? { base: "notice-dialog", body: "notice-body" }
          : { base: "my-auto max-w-[416px] sm:my-auto", wrapper: "hide-scrollbar" }}
        scrollBehavior={preview ? "inside" : "outside"} backdrop="opaque" placement="center" hideCloseButton>
        <ModalContent>
          {onClose => preview ? (
            <>
              <NoticeHeader kind="confirm">为用户 {preview.userName} (#{form.userId}) 记账 {Number(form.amount)} 元</NoticeHeader>
              <ModalBody className="gap-3.5 py-0 text-sm leading-[22px]">
                <p>当前操作的是用户的「{balanceLabel}」，以下是预览结果，以点击确定后为准。</p>
                <p>操作前余额: {preview.before} 元</p>
                <p>操作后余额: {preview.after} 元</p>
                <p className={Number(preview.after) < 0 ? "text-danger" : ""}>若操作后余额为负数，则操作无法完成。</p>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" variant="bordered" className="dialog-btn" isDisabled={saving} onPress={() => setPreview(null)}>取消</Button>
                <Button size="sm" color="primary" className="dialog-btn" isDisabled={Number(preview.after) < 0} isLoading={saving} onPress={submit}>确定</Button>
              </ModalFooter>
            </>
          ) : (
            <>
              <ModalHeader>手动记账</ModalHeader>
              <ModalBody className="py-0">
                <p className="text-sm mb-4">{wallet ? "手动记账，负数金额代表扣除。" : "手动记账，负数金额代表扣除佣金，不影响钱包余额。"}</p>
                <div className="dialog-form flex flex-col gap-4">
                  <StepNumberInput labelPlacement="outside-top" autoComplete="off" size="sm" variant="bordered"
                    label="用户 ID" inputMode="numeric" min={1} step={1} value={form.userId} isReadOnly={saving}
                    onValueChange={userId => setForm(prev => ({ ...prev, userId }))}
                    isInvalid={!!errors.userId} errorMessage={errors.userId} />
                  <Textarea labelPlacement="outside-top" autoComplete="off" size="sm" variant="bordered"
                    label="订单信息" maxLength={500} value={form.info} isReadOnly={saving}
                    disableAutosize rows={4}
                    classNames={{ inputWrapper: "p-0", input: "h-24 min-h-8 resize-y px-2 py-1" }}
                    onValueChange={info => setForm(prev => ({ ...prev, info }))} />
                  <StepNumberInput labelPlacement="outside-top" autoComplete="off" size="sm" variant="bordered"
                    label="金额" unit="元" step="0.01" value={form.amount} isReadOnly={saving}
                    onValueChange={amount => setForm(prev => ({ ...prev, amount }))}
                    isInvalid={!!errors.amount} errorMessage={errors.amount} />
                </div>
              </ModalBody>
              <ModalFooter>
                <Button size="sm" variant="bordered" className="dialog-btn" isDisabled={saving} onPress={onClose}>取消</Button>
                <Button size="sm" color="primary" className="dialog-btn" isLoading={saving} onPress={submit}>确定</Button>
              </ModalFooter>
            </>
          )}
        </ModalContent>
      </Modal>
    </>
  );
}
