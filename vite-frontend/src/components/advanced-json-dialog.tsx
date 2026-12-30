import { useRef, useState } from "react";
import { Button } from "@heroui/button";
import { tr } from "@/i18n";
import { jsonDraft, type EditorKind } from "@/utils/json-draft";
import { saveShortcut } from "@/utils/save-shortcut";
import { Modal, ModalBody, ModalContent, ModalFooter, ModalHeader } from "./draggable-modal";
import { JsonEditor } from "./json-editor";

export function useAdvancedJson<T extends { id: number; name: string }>(kind: EditorKind) {
  const [editor, setEditor] = useState<{
    target: T;
    original: string;
    text: string;
    draft: ReturnType<typeof jsonDraft>;
  } | null>(null);
  const version = useRef(0);

  function open(target: T, original: string) {
    version.current++;
    const draft = jsonDraft(kind, target.id);
    setEditor({ target, original, text: draft.read() ?? original, draft });
  }

  function change(text: string) {
    if (!editor) return;
    version.current++;
    editor.draft.change(text, editor.original);
    setEditor({ ...editor, text });
  }

  function saved(submitted: number) {
    editor?.draft.saved(editor.text);
    if (submitted === version.current) setEditor(null);
  }

  return { target: editor?.target, text: editor?.text ?? "", version, open, saved,
    dialog: {
      target: editor?.target, text: editor?.text ?? "", change,
      dirty: editor !== null && editor.text !== editor.original,
      discard: () => { if (editor) change(editor.original); },
      close: () => setEditor(null),
    },
  };
}

type Props = ReturnType<typeof useAdvancedJson>["dialog"] & {
  ariaLabel: string;
  loading: boolean;
  submit: () => void;
};

export function AdvancedJsonDialog({ target, text, change, dirty, discard, close, ariaLabel, loading, submit }: Props) {
  return (
    <Modal isOpen={!!target} onClose={close} size="lg" scrollBehavior="outside" backdrop="opaque" placement="center" hideCloseButton classNames={{ base: "max-w-[520px]" }}>
      <ModalContent onKeyDownCapture={saveShortcut(submit, loading)}>
        <ModalHeader>{target?.name} (#{target?.id})</ModalHeader>
        <ModalBody className="py-0">
          <JsonEditor ariaLabel={ariaLabel} value={text} onChange={change} />
        </ModalBody>
        <ModalFooter>
          {dirty && (
            <button type="button" disabled={loading} className="discard-json-draft mr-auto text-sm text-default-500 disabled:opacity-50" onClick={discard}>
              {tr("丢弃草稿")}
            </button>
          )}
          <Button size="sm" variant="bordered" className="dialog-btn" onPress={close}>{tr("取消")}</Button>
          <Button size="sm" color="primary" className="dialog-btn" isLoading={loading} aria-keyshortcuts="Control+S Meta+S" onPress={submit}>{tr("确定")}</Button>
        </ModalFooter>
      </ModalContent>
    </Modal>
  );
}
