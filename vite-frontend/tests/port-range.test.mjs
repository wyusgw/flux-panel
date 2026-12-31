import assert from "node:assert/strict";
import test from "node:test";
import { formatPortRange, parsePortRange } from "../src/utils/port-range.ts";

test("single ports, blank defaults and existing ranges round trip", () => {
  for (const [text, start, end] of [["443",443,443], ["",1000,65535], ["1 - 65535",1,65535]]) {
    const ports = parsePortRange(text);
    assert.deepEqual(ports, { portSta: start, portEnd: end, portRanges: "" });
    assert.deepEqual(parsePortRange(formatPortRange(ports)), ports);
  }
  assert.equal(formatPortRange({portSta: 2000, portEnd: 3000}), "2000-3000");
});

test("multiple ranges normalize overlaps and full-width punctuation without filling gaps", () => {
  const ports = parsePortRange("８０８０，443、2000－2500; 2200-3000,3001,443");
  assert.deepEqual(ports, {portSta: 443, portEnd: 443, portRanges: "443,2000-3001,8080"});
  assert.deepEqual(parsePortRange(formatPortRange(ports)), ports);
  assert.equal(parsePortRange("1,2-65535").portRanges, "");
});

test("reject the entire list when any segment is malformed", () => {
  for (const range of ["0", "443,", "443,65536", "2000-1000", "1000-", "1,,3", "1 3", "1.5", "1-2-3"]) {
    assert.equal(parsePortRange(range), null, range);
  }
});
