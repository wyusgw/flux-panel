import assert from "node:assert/strict";
import test from "node:test";
import { formatTcpPing } from "../src/utils/tcp-ping.ts";

test("ten TCP connections use zero-based sequences and population standard deviation", () => {
  const attempts = Array.from({ length: 10 }, (_, i) => ({ seq: i + 1, success: true, timeMs: 10 + i % 2 }));
  const lines = formatTcpPing("example.test", 443, attempts).map(line => line.text);
  assert.equal(lines[0], "TCP PING example.test:443");
  assert.equal(lines[1], "from example.test:443: tcp_seq=0 time=10.000 ms");
  assert.equal(lines[10], "from example.test:443: tcp_seq=9 time=11.000 ms");
  assert.equal(lines[12], "10 connections attempted, 10 succeeded, 0.0% failed");
  assert.equal(lines[13], "connect-time min/avg/max/stddev = 10.000/10.500/11.000/0.500 ms");
});

test("failed attempts stay visible but do not affect connection times", () => {
  const failure = { seq: 1, success: false, timeMs: 0, error: "timeout" };
  const lines = formatTcpPing("::1", 80, [failure, { seq: 2, success: true, timeMs: 1.234 }]);
  assert.deepEqual(lines[1], { text: "from [::1]:80: tcp_seq=0 failed: timeout", failed: true });
  assert.match(lines.at(-2).text, /50\.0% failed/);
  assert.match(lines.at(-1).text, /1.234\/1.234\/1.234\/0.000 ms/);
  assert.match(formatTcpPing("::1", 80, [failure]).at(-1).text, /100\.0% failed/);
});
