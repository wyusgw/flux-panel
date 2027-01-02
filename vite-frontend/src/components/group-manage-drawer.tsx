import { saveShortcut } from "@/utils/save-shortcut";
import { groupLabel, type GroupLabelSource } from "@/utils/group-label";
import { tr } from "../i18n/index.ts";
import { useId, useRef, useState } from "react";
import { Button } from "@heroui/button";
import { Input } from "@heroui/input";
import { Modal, ModalBody, ModalContent, ModalHeader } from "@/components/draggable-modal";

import { CloseOutlined } from "@/components/ant-icons";
import { EmptyState } from "@/components/empty-state";
import { DeleteIcon, EditIcon } from "@/components/icons";
import { Popconfirm } from "@/components/popconfirm";

const primaryActionClass = "dialog-btn w-16 rounded-md px-0 text-white dark:bg-[#1668dc]";

interface GroupManageDrawerProps<T extends GroupLabelSource> {
  isOpen: boolean;
  onOpenChange: (open: boolean) => void;
  groups: T[];
  /** 分组里的项目数量 */
  count: (group: T) => number;
  nameInput: string;
  onNameInputChange: (value: string) => void;
  editing: boolean;
  onCancelEdit: () => void;
  onSubmit: () => void;
  submitting: boolean;
  onEdit: (group: T) => void;
  onDelete: (group: T) => void;
}

/** 分组管理侧栏：从右侧滑出，整列高度，点击未遮挡的空白处关闭。转发规则和单端隧道共用 */
export function GroupManageDrawer<T extends GroupLabelSource>({
  isOpen,
  onOpenChange,
  groups,
  count,
  nameInput,
  onNameInputChange,
  editing,
  onCancelEdit,
  onSubmit,
  submitting,
  onEdit,
  onDelete,
}: GroupManageDrawerProps<T>) {
  const nameId = useId();
  const [deleteGroupId, setDeleteGroupId] = useState<number | null>(null);
  const popoverHost = useRef<HTMLDivElement>(null);
  const [addOpen, setAddOpen] = useState(false);

  return (
    <Modal
      isOpen={isOpen}
      onOpenChange={(open) => {
        if (!open) {
          setAddOpen(false);
          setDeleteGroupId(null);
        }
        onOpenChange(open);
      }}
      hideCloseButton
      scrollBehavior="inside"
      backdrop="opaque"
      radius="none"
      classNames={{
        wrapper: 'justify-end items-stretch',
        backdrop: 'bg-black/50',
        // HeroUI 在宽屏下给弹窗加了 sm:mx-6 和圆角，要用 ! 覆盖才能贴住右边
        base: 'group-manage-drawer !m-0 h-full max-h-full w-[300px] max-w-full !rounded-none',
      }}
      motionProps={{
        variants: {
          enter: { x: 0, opacity: 1, transition: { duration: 0.25, ease: 'easeOut' } },
          exit: { x: 80, opacity: 0, transition: { duration: 0.18, ease: 'easeIn' } },
        },
        initial: { x: 80, opacity: 0 },
      }}
    >
      <ModalContent onKeyDownCapture={saveShortcut(editing ? onSubmit : undefined, submitting)}>
        {(onClose) => (
          <>
            <ModalHeader className="flex items-center gap-3.5 h-[57px] shrink-0 !pl-[26px] !pr-6 !py-4 border-b border-default-200 dark:border-[#424242]">
              <button type="button" aria-label={tr("关闭")} onClick={onClose} className="dialog-close inline-flex size-6 items-center justify-center text-default-500 hover:text-foreground transition-colors">
                <CloseOutlined className="w-4 h-4" />
              </button>
              <h2 className="text-base font-semibold">{tr("分组管理")}</h2>
            </ModalHeader>
            <ModalBody className="p-6 gap-3.5">
              <div className="shrink-0 rounded-lg border border-default-200 dark:border-[#424242] overflow-hidden">
                <div className="px-6 py-3 border-b border-default-200 dark:border-[#424242] text-sm leading-[22px] font-semibold">{tr("现有分组列表")}</div>
                {groups.length === 0 ? (
                  <div className="py-6"><EmptyState compact /></div>
                ) : (
                  <div className="max-h-72 overflow-y-auto divide-y divide-default-100">
                    {groups.map(group => (
                      <div key={group.id} className="flex items-center justify-between gap-2 px-6 py-3">
                        <div className="min-w-0">
                          <p className="text-sm leading-[22px] font-semibold truncate">{groupLabel(group)}</p>
                          <p className="mt-1 text-sm leading-[22px] text-default-500 dark:text-[#929292]">{tr("项目数量:")} {count(group)}</p>
                        </div>
                        <div className="group-row-actions mr-1 flex shrink-0 items-center gap-[3.5px]">
                          <button type="button" className="text-primary dark:text-[#1677ff]" aria-label={tr("编辑分组 {0}", groupLabel(group))} onClick={() => onEdit(group)}>
                            <EditIcon className="size-3.5" />
                          </button>
                          <span aria-hidden="true" className="h-3.5 w-px bg-default-200" />
                          <Popconfirm
                            title={tr("删除后项目会变回未分组。确定删除？")}
                            portalContainer={popoverHost.current ?? undefined}
                            isOpen={deleteGroupId === group.id}
                            onOpenChange={open => setDeleteGroupId(current => open ? group.id : current === group.id ? null : current)}
                            trigger={
                              <button type="button" className="text-danger dark:text-[#ff4d4f]" aria-label={tr("删除分组 {0}", groupLabel(group))}>
                                <DeleteIcon className="size-3.5" />
                              </button>
                            }
                            onConfirm={() => {
                              setDeleteGroupId(null);
                              onDelete(group);
                            }}
                          />
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </div>

              <div>
                <label htmlFor={nameId} className="mb-1.5 block text-xs font-semibold leading-[19px] text-default-500 dark:text-[#929292]">
                  {editing ? tr("编辑分组名称") : tr("新增分组")}
                </label>
                <Input id={nameId} classNames={{ inputWrapper: "h-8 min-h-8 rounded-md border px-3 dark:border-[#424242]", input: "text-sm dark:placeholder:text-[#606060]" }} size="sm" autoComplete="off" variant="bordered"
                  placeholder={tr("请输入分组名称")} value={nameInput} isDisabled={submitting}
                  onChange={(event) => onNameInputChange(event.target.value)} />
                <div className="mt-2 flex items-center gap-2">
                  {editing ? (
                    <>
                      <Button size="sm" color="primary" className={primaryActionClass}
                        aria-label={tr("更新")} isLoading={submitting} aria-keyshortcuts={editing ? "Control+S Meta+S" : undefined} onPress={onSubmit}>
                        {!submitting && <span className="pl-[0.2em]">{tr("更新")}</span>}
                      </Button>
                      <Button size="sm" variant="bordered" className="dialog-btn w-16 rounded-md px-0 shadow-sm dark:!border-[#424242] dark:bg-[#141414] dark:text-[#e5e5e5]" onPress={onCancelEdit}>
                        <span className="pl-[0.2em]">{tr("取消")}</span>
                      </Button>
                    </>
                  ) : (
                    <Popconfirm title={tr("确定添加?")} placement="top" portalContainer={popoverHost.current ?? undefined}
                      isOpen={addOpen} onOpenChange={setAddOpen}
                      trigger={
                        <Button size="sm" color="primary" className={primaryActionClass} aria-label={tr("添加")} isLoading={submitting}>
                          {!submitting && <span className="pl-[0.2em]">{tr("添加")}</span>}
                        </Button>
                      }
                      onConfirm={() => { setAddOpen(false); onSubmit(); }} />
                  )}
                </div>
              </div>

              <p className="mt-3.5 border-l-[3px] border-default-200 pl-2.5 text-sm leading-[22px] text-default-600 dark:border-[#303030] dark:text-[#ccc]">
                {tr("添加或删除项目后，分组的项目数量可能会延迟更新。")}
              </p>
            </ModalBody>
            {/* 浮层留在侧栏的焦点范围内，以视口宽度定位，避免侧栏左边界将箭头推离按钮中心。 */}
            <div ref={popoverHost} className="pointer-events-none absolute inset-y-0 right-0 w-screen [&>*]:pointer-events-auto" />
          </>
        )}
      </ModalContent>
    </Modal>
  );
}
