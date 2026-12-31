import assert from "node:assert/strict";
import test from "node:test";
import { formatAttemptTime, formatDiagnosisTime, lookingGlassTime } from "../src/utils/diagnosis-time.ts";

test("TCP attempts display at most two decimals without floating-point noise", () => {
  const times = [28.905689, 35.624345000000005, 32.356061, 28.980461, 29.623967];
  assert.deepEqual(times.map(formatAttemptTime), ["28.91 ms", "35.62 ms", "32.36 ms", "28.98 ms", "29.62 ms"]);
  assert.equal(formatAttemptTime(0), "0 ms");
  assert.equal(formatAttemptTime(1.5), "1.5 ms");
  for (const time of [undefined, null, -1, Infinity, NaN]) assert.equal(formatAttemptTime(time), undefined);
});

test("forward and LookingGlass use the same precision and preserve zero", () => {
  assert.equal(formatDiagnosisTime(0), "用时 0 ms");
  assert.equal(formatDiagnosisTime(12.3456), "用时 12.35 ms");
  for (const time of [undefined, null, -1, Infinity, NaN]) assert.equal(formatDiagnosisTime(time), undefined);
  assert.equal(lookingGlassTime("ping", { averageTime: 2.5 }, 950).text, "用时 2.5 ms");
});

test("ICMP reads the average from Linux, BSD and BusyBox summaries", () => {
  for (const summary of ["rtt min/avg/max/mdev", "round-trip min/avg/max/stddev", "round-trip min/avg/max"]) {
    const output = `time=1 ms\r\n${summary} = 1.00/3.456/6.00 ms\r\n`;
    assert.equal(lookingGlassTime("icmp_ping", {output}, 9000).text, "用时 3.46 ms");
  }
});

test("DNS query time takes precedence over the request duration", () => {
  assert.equal(lookingGlassTime("dns", {output: ";; Query time: 9 msec"}, 100).text, "用时 9 ms");
});

test("missing measurements fall back to each target's own elapsed time", () => {
  for (const type of ["ping", "icmp_ping", "dns", "mtr", "traceroute"]) {
    const result = lookingGlassTime(type, {output: "1 example.test 3.456 ms", averageTime: -1}, 145.678);
    assert.equal(result.text, "用时 145.68 ms");
    assert.match(result.title, /请求总用时/);
  }
});
