import assert from "node:assert/strict";
import test from "node:test";
import { tokenizeJson } from "../src/utils/json-highlight.ts";

test("paired brackets share a color at each nesting depth", () => {
  const { tokens, pairs } = tokenizeJson("[{[]},{}]");
  const colors = tokens.map(t => t.color);
  assert.equal(new Set(colors.slice(0, 3)).size, 3);
  assert.equal(colors[1], colors[6]);
  assert.equal(pairs.size, 8);
  for (const [start, end] of pairs) {
    assert.equal(pairs.get(end), start);
    assert.equal(colors[start], colors[end]);
  }
});

test("escaped quotes and brackets in string values do not affect pairs", () => {
  const text = JSON.stringify({ key: '💡 " [ } ]', value: true }, null, 2);
  const { tokens, pairs } = tokenizeJson(text);
  assert.equal(tokens.map(t => t.text).join(""), text);
  assert.equal(pairs.size, 2);
  assert.equal(pairs.get(0), text.length - 1);
});

test("unfinished strings and mismatched brackets do not produce false matches", () => {
  for (const text of ['["unfinished ]', '{]', '[{]}']) {
    const { tokens, pairs } = tokenizeJson(text);
    assert.equal(pairs.size, 0);
    assert.equal(tokens.map(t => t.text).join(""), text);
  }
});
