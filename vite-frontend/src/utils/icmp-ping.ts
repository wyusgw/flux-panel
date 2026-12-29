// 只使用节点返回且已脱敏的文本，保留原始精度、超时和异常信息。
export function formatIcmpPing(output: string, translate?: (source: string, ...values: unknown[]) => string): string {
  const lines = output.trimEnd().split(/\r?\n/);
  if (!lines[0].startsWith("PING ")) return output;

  // iputils 从 1 开始，BSD 和 BusyBox 从 0 开始。不能用行号代替序号，丢包会留下空缺。
  const iputils = / \d+(?:\(\d+\))? bytes of data\.$/.test(lines[0]);
  const normalized = lines.map((line) => {
    if (iputils) {
      line = line.replace(/^(PING .+) (\d+)(?:\(\d+\))? bytes of data\.$/, "$1: $2 data bytes")
        .replace(/\bicmp_seq=(\d+)\b/, (_, seq) => 'icmp_seq=' + (Number(seq) - 1));
    }
    const summary = /^(\d+) packets? transmitted, (\d+) (?:packets? )?received, (\d+(?:\.\d+)?)% packets? loss(?:, time \d+ms)?$/.exec(line);
    if (summary) {
      const [, sent, received, loss] = summary;
      const percent = loss.includes(".") ? loss : loss + ".0";
      if (translate) return translate("发出 {0} 个包，收到 {1} 个包，丢包率 {2}%", sent, received, percent);
      return sent + (sent === "1" ? " packet" : " packets") + " transmitted, " + received + " received, " + percent + "% packet loss";
    }
    return line
      .replace(/^rtt min\/avg\/max\/mdev = /, "round-trip min/avg/max/stddev = ");
  }).join("\n").replace(/\n\n(?=--- .+ ping statistics ---)/, "\n");
  if (!translate) return normalized;
  return normalized.split("\n").map(line => line
    .replace(/^(PING .+: )([0-9]+) data bytes$/, (_, prefix, size) => prefix + translate("{0} 字节数据", size))
    .replace(/^(\d+) bytes from (.+): icmp_seq=/, (_, bytes, host) => translate("来自 {1} 的 {0} 字节回复", bytes, host) + ": icmp_seq=")
    .replace(/^--- (.+) ping statistics ---$/, (_, host) => "--- " + translate("{0} 的 Ping 统计", host) + " ---")
    .replace(/^round-trip min\/avg\/max\/stddev = /, () => translate("往返耗时 最小/平均/最大/标准差") + " = ")
    .replace(/^Request timeout for icmp_seq /, () => translate("请求超时") + " icmp_seq ")
  ).join("\n");
}
