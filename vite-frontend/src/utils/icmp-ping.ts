// 只使用节点返回且已脱敏的文本，保留原始精度、超时和异常信息。
export function formatIcmpPing(output: string): string {
  const lines = output.trimEnd().split(/\r?\n/);
  if (!lines[0].startsWith("PING ")) return output;

  // iputils 从 1 开始，BSD 和 BusyBox 从 0 开始。不能用行号代替序号，丢包会留下空缺。
  const iputils = / \d+(?:\(\d+\))? bytes of data\.$/.test(lines[0]);
  return lines.map((line) => {
    if (iputils) {
      line = line.replace(/^(PING .+) (\d+)(?:\(\d+\))? bytes of data\.$/, "$1: $2 data bytes")
        .replace(/\bicmp_seq=(\d+)\b/, (_, seq) => 'icmp_seq=' + (Number(seq) - 1));
    }
    return line
      .replace(/^(\d+ packets transmitted, \d+) (?:packets )?received, (\d+(?:\.\d+)?)% packets? loss(?:, time \d+ms)?$/,
        (_, counts, loss) => counts + " packets received, " + (loss.includes(".") ? loss : loss + ".0") + "% packets loss")
      .replace(/^rtt min\/avg\/max\/mdev = /, "round-trip min/avg/max/stddev = ");
  }).join("\n").replace(/\n\n(?=--- .+ ping statistics ---)/, "\n");
}
