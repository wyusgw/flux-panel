package com.admin.common.utils;

import com.admin.entity.Node;

import java.util.BitSet;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 旧节点使用起止端口，多段节点按列表取并集，不能用最小和最大端口代替。 */
public final class PortRanges {
    private PortRanges() {}

    private static final Pattern SEGMENT = Pattern.compile("([0-9]{1,5})(?:-([0-9]{1,5}))?");
    private static final String ERROR = "端口范围无效，请输入 1-65535 内的端口或范围，用逗号分隔";

    public static void validate(String ranges, Integer start, Integer end) {
        if (ranges != null && !ranges.isEmpty()) parse(ranges, start, end);
    }

    public static BitSet allowed(Node node) {
        String ranges = node.getPortRanges();
        if (ranges != null && !ranges.isEmpty()) return parse(ranges, node.getPortSta(), node.getPortEnd());
        BitSet ports = new BitSet();
        ports.set(node.getPortSta(), node.getPortEnd() + 1);
        return ports;
    }

    private static BitSet parse(String ranges, Integer start, Integer end) {
        if (ranges.length() > 65535) throw new IllegalArgumentException(ERROR);
        BitSet ports = new BitSet();
        for (String part : ranges.split(",", -1)) {
            Matcher match = SEGMENT.matcher(part);
            if (!match.matches()) throw new IllegalArgumentException(ERROR);
            int low = Integer.parseInt(match.group(1));
            int high = match.group(2) == null ? low : Integer.parseInt(match.group(2));
            if (low < 1 || high > 65535 || high < low) throw new IllegalArgumentException(ERROR);
            if (ports.isEmpty() && (!Objects.equals(start, low) || !Objects.equals(end, high))) {
                throw new IllegalArgumentException(ERROR);
            }
            ports.set(low, high + 1);
        }
        return ports;
    }

    public static Integer firstFree(BitSet allowed, Set<Integer> used) {
        for (int port = allowed.nextSetBit(1); port >= 0; port = allowed.nextSetBit(port + 1)) {
            if (!used.contains(port)) return port;
        }
        return null;
    }
}
