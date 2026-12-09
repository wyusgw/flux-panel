package com.admin.controller;

import com.admin.entity.Node;
import com.admin.service.NodeService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class NodeConnectionConfigTest {
    @Test
    void onlyEnrolledNodesReceiveTheConfiguredWebSocketAddress() throws Exception {
        var controller = new FlowController();
        controller.nodeService = mock(NodeService.class);
        ReflectionTestUtils.setField(controller, "nodeWebSocketUrl", "wss://nodes.example.com/connect");
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(get("/flow/config")).andExpect(status().isUnauthorized());
        mvc.perform(get("/flow/config").header("X-Node-Secret", "unknown")).andExpect(status().isUnauthorized());
        when(controller.nodeService.getOne(any())).thenReturn(new Node());
        mvc.perform(get("/flow/config").header("X-Node-Secret", "enrolled"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.websocketUrl").value("wss://nodes.example.com/connect"));
    }
}
