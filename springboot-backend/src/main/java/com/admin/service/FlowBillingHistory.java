package com.admin.service;

import com.admin.entity.Forward;
import com.admin.entity.Tunnel;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

@Service
public class FlowBillingHistory {

    public enum Source { TUNNEL, DEVICE_GROUP }

    public record Rate(boolean singleDirection, BigDecimal multiplier) {
        public Rate {
            multiplier = Objects.requireNonNullElse(multiplier, BigDecimal.ONE);
        }

        public static Rate of(Integer flow, BigDecimal multiplier) {
            return new Rate(Integer.valueOf(1).equals(flow), multiplier);
        }
    }

    public record Route(Integer tunnelId, Long inDeviceGroupId, Long entryNodeId, Rate rate) {
        public static Route of(Forward rule, Tunnel tunnel) {
            return new Route(rule.getTunnelId(), rule.getInDeviceGroupId(), tunnel == null ? null : tunnel.getInNodeId(),
                    tunnel == null ? Rate.of(null, null) : Rate.of(tunnel.getFlow(), tunnel.getTrafficRatio()));
        }

        public boolean sameAttachment(Route other) {
            return Objects.equals(tunnelId, other.tunnelId)
                    && Objects.equals(inDeviceGroupId, other.inDeviceGroupId)
                    && Objects.equals(entryNodeId, other.entryNodeId);
        }

        public Route withEntry(Long nodeId) {
            return new Route(tunnelId, inDeviceGroupId, nodeId, rate);
        }
    }

    public record DeletedForward(Forward forward, Route route, long deletedAt) {}

    private final JdbcTemplate jdbc;

    public FlowBillingHistory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Rate at(Source source, Long id, long sampledAt, Rate current) {
        if (id == null) {
            return current;
        }
        return jdbc.query("SELECT single_direction, multiplier FROM flow_billing_history "
                        + "WHERE source_type = ? AND source_id = ? AND effective_at <= ? "
                        + "ORDER BY effective_at DESC LIMIT 1",
                (rs, row) -> new Rate(rs.getBoolean("single_direction"), rs.getBigDecimal("multiplier")),
                source.name(), id, sampledAt).stream().findFirst().orElse(current);
    }

    // Call in the same transaction as the tariff update, with the source row locked.
    public void recordChange(Source source, long id, Rate previous, Rate next, long now) {
        if (previous.singleDirection() == next.singleDirection()
                && previous.multiplier().compareTo(next.multiplier()) == 0) {
            return;
        }

        Long latest = jdbc.queryForList("SELECT effective_at FROM flow_billing_history "
                        + "WHERE source_type = ? AND source_id = ? ORDER BY effective_at DESC LIMIT 1 FOR UPDATE",
                Long.class, source.name(), id).stream().findFirst().orElse(null);
        if (latest == null) {
            insert(source, id, 0L, previous);
        }
        insert(source, id, after(latest, now), next);
    }

    public List<Long> rateBoundaries(Route route, long start, long end) {
        boolean tunnel = route.tunnelId() != null;
        Long id = tunnel ? Long.valueOf(route.tunnelId()) : route.inDeviceGroupId();
        return id == null ? List.of() : jdbc.queryForList(
                "SELECT effective_at FROM flow_billing_history WHERE source_type = ? AND source_id = ? "
                        + "AND effective_at > ? AND effective_at < ?",
                Long.class, tunnel ? Source.TUNNEL.name() : Source.DEVICE_GROUP.name(), id, start, end);
    }

    public List<Long> routeBoundaries(long forwardId, long start, long end) {
        return jdbc.queryForList("SELECT effective_at FROM forward_flow_route WHERE forward_id = ? "
                + "AND effective_at > ? AND effective_at < ?", Long.class, forwardId, start, end);
    }

    public List<Long> entryBoundaries(Route route, long start, long end) {
        return route.inDeviceGroupId() == null ? List.of() : jdbc.queryForList(
                "SELECT effective_at FROM device_group_flow_entry WHERE device_group_id = ? "
                        + "AND effective_at > ? AND effective_at < ?", Long.class, route.inDeviceGroupId(), start, end);
    }

    // Retain the last deployment so acknowledged node data can still be charged after deletion.
    public void archiveForward(Forward forward, Route route, long deletedAt) {
        jdbc.update("INSERT INTO deleted_forward_flow (forward_id, user_id, tunnel_id, in_device_group_id, "
                        + "entry_node_id, single_direction, multiplier, deleted_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                forward.getId(), forward.getUserId(), route.tunnelId(), route.inDeviceGroupId(), route.entryNodeId(),
                route.rate().singleDirection(), route.rate().multiplier(), deletedAt);
    }

    public DeletedForward deletedForward(long forwardId) {
        return jdbc.query("SELECT user_id, tunnel_id, in_device_group_id, entry_node_id, single_direction, multiplier, deleted_at "
                        + "FROM deleted_forward_flow WHERE forward_id = ?", (rs, row) -> {
                    Forward forward = new Forward();
                    forward.setId(forwardId);
                    forward.setUserId(rs.getInt("user_id"));
                    forward.setTunnelId(rs.getObject("tunnel_id", Integer.class));
                    forward.setInDeviceGroupId(rs.getObject("in_device_group_id", Long.class));
                    Route route = new Route(forward.getTunnelId(), forward.getInDeviceGroupId(),
                            rs.getObject("entry_node_id", Long.class),
                            new Rate(rs.getBoolean("single_direction"), rs.getBigDecimal("multiplier")));
                    return new DeletedForward(forward, route, rs.getLong("deleted_at"));
                }, forwardId).stream().findFirst().orElse(null);
    }

    public Route configuredRoute(Integer tunnelId, Long inDeviceGroupId) {
        Route missing = new Route(tunnelId, inDeviceGroupId, null, Rate.of(null, null));
        if (tunnelId != null) {
            return jdbc.query("SELECT in_node_id, flow, traffic_ratio FROM tunnel WHERE id = ?",
                    (rs, row) -> new Route(tunnelId, null, rs.getObject("in_node_id", Long.class),
                            Rate.of(rs.getObject("flow", Integer.class), rs.getBigDecimal("traffic_ratio"))),
                    tunnelId).stream().findFirst().orElse(missing);
        }
        if (inDeviceGroupId != null) {
            return jdbc.query("SELECT node_id, ratio FROM device_group WHERE id = ?",
                    (rs, row) -> new Route(null, inDeviceGroupId, rs.getObject("node_id", Long.class),
                            new Rate(false, rs.getBigDecimal("ratio"))),
                    inDeviceGroupId).stream().findFirst().orElse(missing);
        }
        return missing;
    }

    public Route routeAt(long forwardId, long sampledAt, Route current) {
        Route route = jdbc.query("SELECT tunnel_id, in_device_group_id, entry_node_id, single_direction, multiplier "
                        + "FROM forward_flow_route WHERE forward_id = ? AND effective_at <= ? "
                        + "ORDER BY effective_at DESC LIMIT 1",
                (rs, row) -> new Route(rs.getObject("tunnel_id", Integer.class), rs.getObject("in_device_group_id", Long.class),
                        rs.getObject("entry_node_id", Long.class),
                        new Rate(rs.getBoolean("single_direction"), rs.getBigDecimal("multiplier"))),
                forwardId, sampledAt).stream().findFirst().orElse(current);

        if (route.tunnelId() != null || route.inDeviceGroupId() == null) {
            return route;
        }
        return jdbc.query("SELECT entry_node_id FROM device_group_flow_entry "
                        + "WHERE device_group_id = ? AND effective_at <= ? ORDER BY effective_at DESC LIMIT 1",
                (rs, row) -> route.withEntry(rs.getObject("entry_node_id", Long.class)),
                route.inDeviceGroupId(), sampledAt).stream().findFirst().orElse(route);
    }

    public void recordRouteChange(long forwardId, Route prior, Route next, long now) {
        if (prior.sameAttachment(next)) {
            return;
        }
        Long latest = jdbc.queryForList("SELECT effective_at FROM forward_flow_route "
                        + "WHERE forward_id = ? ORDER BY effective_at DESC LIMIT 1 FOR UPDATE", Long.class, forwardId)
                .stream().findFirst().orElse(null);
        if (latest == null) {
            insertRoute(forwardId, 0, prior);
        }
        insertRoute(forwardId, after(latest, now), next);
    }

    public void recordDeviceEntryChange(long groupId, Long previousNode, Long newNode, long now) {
        if (Objects.equals(previousNode, newNode)) {
            return;
        }
        Long latest = jdbc.queryForList("SELECT effective_at FROM device_group_flow_entry "
                        + "WHERE device_group_id = ? ORDER BY effective_at DESC LIMIT 1 FOR UPDATE", Long.class, groupId)
                .stream().findFirst().orElse(null);
        String insert = "INSERT INTO device_group_flow_entry (device_group_id, effective_at, entry_node_id) VALUES (?, ?, ?)";
        if (latest == null) {
            jdbc.update(insert, groupId, 0L, previousNode);
        }
        jdbc.update(insert, groupId, after(latest, now), newNode);
    }

    private static long after(Long latest, long now) {
        return latest == null ? now : Math.max(now, latest + 1);
    }

    private void insertRoute(long forwardId, long effectiveAt, Route route) {
        jdbc.update("INSERT INTO forward_flow_route (forward_id, effective_at, tunnel_id, in_device_group_id, "
                        + "entry_node_id, single_direction, multiplier) VALUES (?, ?, ?, ?, ?, ?, ?)",
                forwardId, effectiveAt, route.tunnelId(), route.inDeviceGroupId(), route.entryNodeId(),
                route.rate().singleDirection(), route.rate().multiplier());
    }

    private void insert(Source source, long id, long effectiveAt, Rate rate) {
        jdbc.update("INSERT INTO flow_billing_history (source_type, source_id, effective_at, single_direction, multiplier) "
                        + "VALUES (?, ?, ?, ?, ?)",
                source.name(), id, effectiveAt, rate.singleDirection(), rate.multiplier());
    }
}
