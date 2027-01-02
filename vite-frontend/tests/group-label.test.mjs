import assert from "node:assert/strict";
import test from "node:test";
import { groupLabel, groupLabelWithId } from "../src/utils/group-label.ts";

test("unnamed groups display their ID without changing the editable name", () => {
  for (const name of [undefined, null, "", " \t　", "\u00a0\u200b\ufeff"]) {
    const group = { id: 11, name };
    assert.equal(groupLabel(group), "#11");
    assert.equal(groupLabelWithId(group), "#11");
    assert.equal(group.name, name);
  }
  assert.equal(groupLabel({ id: 0 }), "#0");
  assert.equal(groupLabel({ id: 11, name: "Taipei" }), "Taipei");
  assert.equal(groupLabelWithId({ id: 11, name: "Taipei" }), "Taipei (#11)");
});
