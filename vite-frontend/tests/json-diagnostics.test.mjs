import assert from "node:assert/strict";
import test from "node:test";
import { checkJson } from "../src/utils/json-diagnostics.ts";

test("valid JSON accepts escaped quotes and punctuation in strings", () => {
  assert.deepEqual(checkJson(JSON.stringify({ a: ['"[]{}:,', false, null, 0] })), []);
});

test("strict JSON marks missing separators, quotes, brackets and invalid comments", () => {
  for (const [text, expected] of [
    ['[1 2]', /逗号/], ['{"x" 1}', /冒号/], ['["abc]', /引号/],
    ['[1', /方括号/], ['{"a":1', /花括号/], ['{]', /不匹配/], ['[/*note*/1]', /注释/],
  ]) assert.match(checkJson(text)[0].message, expected);
});

test("trailing comma points to the comma even when the closing bracket is on another line", () => {
  const text = '{\n  "x": 1,\n}';
  const issues = checkJson(text);
  assert.equal(issues.length, 1);
  const [issue] = issues;
  assert.equal(text[issue.offset], ',');
  assert.deepEqual([issue.line, issue.column], [2, 9]);
});

test("separate errors have independent positions", () => {
  const issues = checkJson('[1 2,\n 3 4]');
  assert.deepEqual(issues.map(i => [i.line, i.column]), [[1, 4], [2, 4]]);
});
