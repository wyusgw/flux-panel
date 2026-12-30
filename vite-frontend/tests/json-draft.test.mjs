import assert from "node:assert/strict";
import { beforeEach, test } from "node:test";
import { jsonDraft } from "../src/utils/json-draft.ts";

let user;
beforeEach(() => {
  user = 1;
  const data = new Map();
  Object.defineProperty(globalThis, "localStorage", { configurable: true, value: {
    getItem: () => "test." + btoa(JSON.stringify({ sub: String(user) })) + ".test",
  } });
  Object.defineProperty(globalThis, "sessionStorage", { configurable: true, value: {
    getItem: key => data.get(key) ?? null,
    setItem: (key, value) => data.set(key, value),
    removeItem: key => data.delete(key),
  } });
});

test("reopening an editor restores unfinished and empty JSON exactly", () => {
  for (const text of ['{\n  "name": ', "", "  "]) {
    jsonDraft("forward", 7).change(text, "{}");
    assert.equal(jsonDraft("forward", 7).read(), text);
  }
});

test("drafts are scoped to account, editor and item", () => {
  jsonDraft("deviceGroup", 7).change("draft", "{}");
  assert.equal(jsonDraft("forward", 7).read(), null);
  assert.equal(jsonDraft("deviceGroup", 8).read(), null);
  user = 2;
  assert.equal(jsonDraft("deviceGroup", 7).read(), null);
  user = 1;
  assert.equal(jsonDraft("deviceGroup", 7).read(), "draft");
});

test("reverting or discarding removes the local draft", () => {
  const draft = jsonDraft("deviceGroup", 9);
  draft.change("draft", "{}");
  draft.change("{}", "{}");
  assert.equal(jsonDraft("deviceGroup", 9).read(), null);
});

test("an older save cannot remove newer edits", () => {
  const draft = jsonDraft("forward", 10);
  draft.change("first", "{}");
  draft.change("second", "{}");
  draft.saved("first");
  assert.equal(draft.read(), "second");
  draft.saved("second");
  assert.equal(draft.read(), null);
});

test("storage limits still allow reopening within the page", () => {
  sessionStorage.setItem = () => { throw new Error("QuotaExceededError"); };
  jsonDraft("forward", 11).change("draft", "{}");
  assert.equal(jsonDraft("forward", 11).read(), "draft");
  jsonDraft("forward", 11).saved("draft");
  assert.equal(jsonDraft("forward", 11).read(), null);
});
