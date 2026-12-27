package com.admin.service.impl;

import com.admin.common.dto.NodeDto;
import com.admin.entity.Node;
import org.junit.jupiter.api.Test;

import javax.validation.Validation;
import javax.validation.Validator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NodeAddressRequiredTest {

    @Test
    void monitorOnlyMayLeaveAddressesBlank() {
        assertFalse(NodeServiceImpl.isAddressMissing("monitor", ""));
        assertFalse(NodeServiceImpl.isAddressMissing("monitor", null));
    }

    @Test
    void otherTypesRequireServerAddress() {
        for (String direction : new String[]{"inbound", "outbound", "both", null}) {
            assertTrue(NodeServiceImpl.isAddressMissing(direction, ""), direction);
            assertTrue(NodeServiceImpl.isAddressMissing(direction, " "), direction);
            assertTrue(NodeServiceImpl.isAddressMissing(direction, null), direction);
            assertFalse(NodeServiceImpl.isAddressMissing(direction, "2.2.2.2"), direction);
        }
    }

    @Test
    void blankEntryIpDefaultsToServerAddress() {
        Node node = new Node();
        node.setServerIp("node.example.com");
        assertEquals("node.example.com", node.entryAddress());
        node.setIp(" ");
        assertEquals("node.example.com", node.entryAddress());
        node.setIp("");
        assertEquals("node.example.com", node.entryAddress());
        node.setServerIp("192.0.2.1,second.example.com");
        assertEquals("192.0.2.1,second.example.com", node.entryAddress());
        assertEquals("", node.getIp());
        node.setIp("1.1.1.1,2.2.2.2");
        assertEquals("1.1.1.1,2.2.2.2", node.entryAddress());
        node.setServerIp("");
        node.setIp("");
        assertEquals("", node.entryAddress());
    }

    @Test
    void selfHostedDeviceOnlyRequiresTheServerAddress() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        com.admin.common.dto.UserDeviceGroupDto create = new com.admin.common.dto.UserDeviceGroupDto();
        create.setName("mine");
        create.setDirection("inbound");
        assertEquals(1, validator.validate(create).size(), "只缺服务器地址");
        create.setServerIp("1.1.1.1");
        assertEquals(0, validator.validate(create).size());

        com.admin.common.dto.UserDeviceGroupUpdateDto update = new com.admin.common.dto.UserDeviceGroupUpdateDto();
        update.setId(1L);
        update.setName("mine");
        update.setServerIp("1.1.1.1");
        assertEquals(0, validator.validate(update).size());
    }

    @Test
    void createDtoAcceptsMissingAddressesButStillValidatesTheRest() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        NodeDto dto = new NodeDto();
        dto.setName("monitor-node");
        dto.setPortSta(1000);
        dto.setPortEnd(65535);
        assertEquals(0, validator.validate(dto).size());

        dto.setName(" ");
        assertEquals(1, validator.validate(dto).size());
    }
}
