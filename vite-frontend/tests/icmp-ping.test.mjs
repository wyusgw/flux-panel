import assert from "node:assert/strict";
import test from "node:test";
import { formatIcmpPing } from "../src/utils/icmp-ping.ts";

const host = "•••.•••.•••.•••";
const header = `PING ${host} (${host}) 56(84) bytes of data.`;
const stats = `--- ${host} ping statistics ---`;
const reply = seq => `64 bytes from ${host}: icmp_seq=${seq} ttl=55 time=11.019 ms`;

test("iputils output follows the ten-reply format and preserves masking", () => {
  const ten = Array.from({ length: 10 }, (_, i) => i);
  const result = formatIcmpPing([
    header, ...ten.map(i => reply(i + 1)), "", stats,
    "10 packets transmitted, 10 received, 0% packet loss, time 9012ms",
    "rtt min/avg/max/mdev = 11.019/11.019/11.019/0.000 ms",
  ].join("\n"));
  assert.equal(result, [
    `PING ${host} (${host}): 56 data bytes`, ...ten.map(reply), stats,
    "10 packets transmitted, 10 packets received, 0.0% packets loss",
    "round-trip min/avg/max/stddev = 11.019/11.019/11.019/0.000 ms",
  ].join("\n"));
  assert.equal(formatIcmpPing(result), result);
});

test("lost replies leave gaps, including leading loss", () => {
  const result = formatIcmpPing([header, reply(2), reply(5), stats,
    "10 packets transmitted, 2 received, 80% packet loss, time 9001ms"].join("\n"));
  assert.deepEqual(result.split("\n").slice(1), [reply(1), reply(4), stats,
    "10 packets transmitted, 2 packets received, 80.0% packets loss"]);
});

test("BSD timeout has no invented latency and unknown output stays unchanged", () => {
  const text = "PING example.test (192.0.2.1): 56 data bytes\nRequest timeout for icmp_seq 0\n10 packets transmitted, 0 packets received, 100.0% packet loss";
  assert.equal(formatIcmpPing(text), text.replace("packet loss", "packets loss"));
  assert.equal(formatIcmpPing("ping: unknown host"), "ping: unknown host");
});
