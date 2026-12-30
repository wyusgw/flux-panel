import assert from "node:assert/strict";
import test from "node:test";
import { saveShortcut } from "../src/utils/save-shortcut.ts";

function press(keys, disabled = false) {
  const result = { saves: 0, blocked: false };
  const handler = saveShortcut(() => result.saves++, disabled);
  handler({
    key: "s", ctrlKey: false, metaKey: false, nativeEvent: {},
    currentTarget: { contains: () => true },
    preventDefault() { result.blocked = true; },
    stopPropagation() {},
    ...keys,
  });
  return result;
}

test("Ctrl+S and Command+S use the dialog save action once", () => {
  for (const keys of [{ ctrlKey: true }, { metaKey: true, key: "S" }]) {
    assert.deepEqual(press(keys), { saves: 1, blocked: true });
    assert.deepEqual(press(keys, true), { saves: 0, blocked: true });
    assert.deepEqual(press({ ...keys, repeat: true }), { saves: 0, blocked: true });
    assert.deepEqual(press({ ...keys, nativeEvent: { isComposing: true } }), { saves: 0, blocked: true });
  }
});

test("unrelated shortcuts, nested portals and dialogs without save keep their behavior", () => {
  assert.equal(saveShortcut(undefined), undefined);
  for (const keys of [
    {}, { ctrlKey: true, key: "z" }, { metaKey: true, shiftKey: true },
    { ctrlKey: true, altKey: true }, { ctrlKey: true, metaKey: true },
    { ctrlKey: true, defaultPrevented: true }, { metaKey: true, currentTarget: { contains: () => false } },
  ]) assert.deepEqual(press(keys), { saves: 0, blocked: false });
});
