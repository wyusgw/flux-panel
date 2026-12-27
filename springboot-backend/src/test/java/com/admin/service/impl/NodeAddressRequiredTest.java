package com.admin.service.impl;

import com.admin.common.dto.NodeDto;
import com.admin.entity.Node;
import org.junit.jupiter.api.Test;

import javax.validation.Validation;
import javax.validation.Validator;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NodeAddressRequiredTest {

    @Test
    void detectedAddressFollowsReconnectsUnlessOverridden() {
        Node node = new Node();
        node.setServerIp(" ");
        node.setDetectedIp("203.0.113.10");
        assertEquals("203.0.113.10", node.entryAddress());
        node.setServerIp("a.example.com,b.example.com");
        node.setDetectedIp("2001:db8::2");
        assertEquals("a.example.com,b.example.com", node.serverAddress());
        node.setIp("entry.example.com");
        node.setServerIp("");
        assertEquals("2001:db8::2", node.serverAddress());
        assertEquals("entry.example.com", node.entryAddress());
        assertEquals("", node.getServerIp());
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
    void selfHostedDeviceAcceptsAutomaticAddress() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        com.admin.common.dto.UserDeviceGroupDto create = new com.admin.common.dto.UserDeviceGroupDto();
        create.setName("mine");
        create.setDirection("inbound");
        assertEquals(0, validator.validate(create).size());
        create.setServerIp("1.1.1.1");
        assertEquals(0, validator.validate(create).size());

        com.admin.common.dto.UserDeviceGroupUpdateDto update = new com.admin.common.dto.UserDeviceGroupUpdateDto();
        update.setId(1L);
        update.setName("mine");
        update.setServerIp("");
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
