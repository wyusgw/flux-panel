package com.admin.common.utils;

import com.admin.common.dto.TcpPingDiagnosisResult;
import com.admin.entity.Node;
import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TcpPingDiagnosisResponseTest {
    @Test
    void acknowledgesOnlyUsableProbeResults() throws Exception {
        for (String body : new String[]{null, "{}", "{\"success\":true}",
                "{\"success\":true,\"averageTime\":3.2,\"packetLoss\":0,\"attempts\":[null]}"}) {
            TcpPingDiagnosisResult result = diagnose(body);
            assertFalse(result.isSuccess(), body);
            assertFalse(result.isRecovered(), body);
            assertFalse(result.isDispatchFailed(), body);
        }

        TcpPingDiagnosisResult success = diagnose("{\"success\":true,\"averageTime\":3.2,\"packetLoss\":25}");
        assertTrue(success.isSuccess());
        assertTrue(success.isRecovered());
        assertEquals(25.0, success.getPacketLoss());

        TcpPingDiagnosisResult failure = diagnose("{\"success\":false,\"errorMessage\":\"timed out\"}");
        assertFalse(failure.isSuccess());
        assertTrue(failure.isRecovered());
        assertEquals("timed out", failure.getMessage());
    }

    @SuppressWarnings("unchecked")
    private TcpPingDiagnosisResult diagnose(String body) throws Exception {
        long nodeId = 49108L;
        WebSocketServer server = new WebSocketServer();
        Node node = new Node();
        node.setId(nodeId);
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("diagnosis-response");
        when(session.isOpen()).thenReturn(true);
        when(session.getAttributes()).thenReturn(Map.of("id", nodeId, "type", "1"));
        doAnswer(call -> {
            TextMessage message = call.getArgument(0);
            JSONObject request = JSONObject.parseObject(message.getPayload());
            JSONObject reply = new JSONObject();
            reply.put("type", "TcpPingResponse");
            reply.put("requestId", request.getString("requestId"));
            reply.put("message", "OK");
            if (body != null) {
                reply.put("data", JSONObject.parseObject(body));
            }
            server.handleTextMessage(session, new TextMessage(reply.toJSONString()));
            return null;
        }).when(session).sendMessage(any());

        var sessions = (Map<Long, WebSocketSession>) ReflectionTestUtils.getField(WebSocketServer.class, "nodeSessions");
        var lastSeen = (Map<Long, Long>) ReflectionTestUtils.getField(WebSocketServer.class, "nodeLastSeen");
        var locks = (Map<String, Object>) ReflectionTestUtils.getField(WebSocketServer.class, "sessionLocks");
        sessions.put(nodeId, session);
        try {
            return TcpPingDiagnosisUtil.performTcpPingDiagnosis(node, "example.invalid", 443, "test", "inbound", null, 4);
        } finally {
            sessions.remove(nodeId);
            lastSeen.remove(nodeId);
            locks.remove(session.getId());
        }
    }
}
