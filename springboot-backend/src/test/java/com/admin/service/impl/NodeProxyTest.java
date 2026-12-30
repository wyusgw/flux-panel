package com.admin.service.impl;

import com.admin.common.dto.NodeSettingsSnapshot;
import com.admin.common.dto.NodeUpdateDto;
import com.admin.common.utils.AESCrypto;
import com.admin.entity.Node;
import com.admin.service.TaskQueueService;
import com.admin.service.TrafficSpoolAliases;
import com.admin.service.impl.task.NodeSettingsSyncTaskHandler;
import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NodeProxyTest {

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void omittedServerAddressPreservesExistingTunnelTarget() {
        NodeServiceImpl service = spy(new NodeServiceImpl());
        Node node = new Node();
        node.setId(8L);
        node.setServerIp("a.example.com,b.example.com");
        node.setDetectedIp("192.0.2.8");
        doReturn(node).when(service).getOne(any());
        doReturn(true).when(service).updateById(any(Node.class));

        NodeUpdateDto update = new NodeUpdateDto();
        update.setId(8L);
        update.setName("renamed");
        update.setPortSta(1000);
        update.setPortEnd(2000);
        assertEquals(0, service.updateNode(update).getCode());
        var saved = ArgumentCaptor.forClass(Node.class);
        org.mockito.Mockito.verify(service).updateById(saved.capture());
        assertEquals(node.getServerIp(), saved.getValue().getServerIp());
        assertEquals(node.entryAddress(), saved.getValue().entryAddress());
    }

    @Test
    void revisedNodeSettingsSaveBeforeDispatchWithoutWaitingForAReply() {
        NodeServiceImpl service = spy(new NodeServiceImpl());
        Node node = new Node();
        node.setId(8L);
        node.setStatus(1);
        node.setVersion("1.2.9");
        node.setHttp(0);
        node.setIp("node.invalid");
        node.setServerIp("node.invalid");
        node.setSettingsRevision(100L);
        doReturn(node).when(service).getOne(any());
        doReturn(true).when(service).updateById(any(Node.class));
        TaskQueueService tasks = mock(TaskQueueService.class);
        when(tasks.enqueue(eq("NODE_SETTINGS_SYNC"), eq("8"), anyString(), eq(List.of(8L)), isNull())).thenReturn(9L);
        NodeSettingsSyncTaskHandler sync = new NodeSettingsSyncTaskHandler();
        ReflectionTestUtils.setField(sync, "taskQueueService", tasks);
        ReflectionTestUtils.setField(service, "nodeSettingsSyncTaskHandler", sync);

        NodeUpdateDto update = new NodeUpdateDto();
        update.setId(8L);
        update.setName("node");
        update.setServerIp("node.invalid");
        update.setPortSta(1000);
        update.setPortEnd(2000);
        update.setHttp(1);

        var result = service.updateNode(update);

        assertEquals(0, result.getCode());
        assertTrue(result.getMsg().contains("等待节点确认"));
        var order = inOrder(service, tasks);
        var desired = ArgumentCaptor.forClass(Node.class);
        order.verify(service).updateById(desired.capture());
        order.verify(tasks).removeByTypeAndKey("NODE_SETTINGS_SYNC", "8");
        order.verify(tasks).enqueue(eq("NODE_SETTINGS_SYNC"), eq("8"), anyString(), eq(List.of(8L)), isNull());
        order.verify(tasks).dispatch(9L);
        assertEquals(1, desired.getValue().getHttp());
        assertTrue(desired.getValue().getSettingsRevision() > 100L);
    }

    @Test
    void fetchingInstallCommandsAfterRotationKeepsTheCredentialFingerprints() {
        NodeServiceImpl service = spy(new NodeServiceImpl());
        Node node = new Node();
        node.setId(8L);
        node.setSecret("current-secret");
        node.setSettingsRevision(120L);
        node.setHttp(1);
        node.setSs(1);
        doReturn(node).when(service).getById(8L);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Panel-Addr", "https://new-panel.invalid:8443");
        request.addHeader("Host", "internal.invalid");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        TrafficSpoolAliases aliases = mock(TrafficSpoolAliases.class);
        List<String> previous = List.of(TrafficSpoolAliases.fingerprint("previous-secret"),
                TrafficSpoolAliases.fingerprint("first-secret"));
        when(aliases.previousTokens(8L)).thenReturn(previous);
        ReflectionTestUtils.setField(service, "trafficSpoolAliases", aliases);

        JSONObject commands = (JSONObject) service.getInstallCommand(8L).getData();
        assertEquals("https://raw.githubusercontent.com/wyusgw/flux-panel/refs/heads/main/scripts/offline.sh",
                commands.getJSONObject("downloadUrls").getString("offlineScript"));
        for (String key : List.of("commandAuto", "commandOverseas", "offlineCommand")) {
            String command = commands.getString(key);
            assertFalse(command.contains(" -c "));
            assertFalse(command.contains("FLUX_NODE_INSTALL_SETTINGS"));
            assertTrue(command.contains("https://new-panel.invalid:8443"));
            assertTrue(command.contains(" -r " + String.join(",", previous)));
            assertFalse(command.contains("previous-secret"));
        }
        String offline = commands.getString("offlineCommand");
        assertEquals("unzip -d /run/flux-panel-offline -o offline.zip fluxnode"
                + " && install -m 700 ./offline.sh /run/flux-panel-offline/offline.sh"
                + " && bash /run/flux-panel-offline/offline.sh"
                + " -a \"https://new-panel.invalid:8443\" -s \"current-secret\" -r " + String.join(",", previous), offline);

        ReflectionTestUtils.setField(service, "releaseTag", "0.2.6");
        ReflectionTestUtils.setField(service, "installScriptSha256", "a".repeat(64));
        String pins = String.join(",", "b".repeat(64), "c".repeat(64), "d".repeat(64));
        ReflectionTestUtils.setField(service, "nodeReleasePins", pins);
        JSONObject releaseCommands = (JSONObject) service.getInstallCommand(8L).getData();
        for (String key : List.of("commandAuto", "commandOverseas")) {
            assertFalse(releaseCommands.getString(key).contains("FLUX_NODE_INSTALL_SETTINGS"));
            assertTrue(releaseCommands.getString(key).contains("FLUX_NODE_RELEASE=0.2.6 FLUX_NODE_RELEASE_PINS=" + pins + " "));
        }
        String bundleDigest = "e".repeat(64);
        ReflectionTestUtils.setField(service, "bundledInstallerSha256", bundleDigest);
        JSONObject bundled = (JSONObject) service.getInstallCommand(8L).getData();
        String installer = "bash <(curl -fLSs https://github.com/wyusgw/flux-panel/releases/download/0.2.6/node-install.sh)";
        String args = " rel_nodeclient \"-t current-secret -u https://new-panel.invalid:8443 -r " + String.join(",", previous);
        assertEquals(installer + args + " -m\"", bundled.getString("commandAuto"));
        assertEquals(installer + args + "\"", bundled.getString("commandOverseas"));
        assertEquals(offline, bundled.getString("offlineCommand"));
        node.setProxy("socks5://user:p%40ss@[::1]:1080");
        JSONObject proxied = (JSONObject) service.getInstallCommand(8L).getData();
        assertEquals(installer + args + " -p socks5://user:p%40ss@[::1]:1080\"", proxied.getString("commandOverseas"));
        JSONObject urls = releaseCommands.getJSONObject("downloadUrls");
        String versionedBase = "https://github.com/wyusgw/flux-panel/releases/download/0.2.6/";
        assertEquals("https://raw.githubusercontent.com/wyusgw/flux-panel/refs/tags/0.2.6/scripts/offline.sh", urls.getString("offlineScript"));
        assertEquals(versionedBase + "flux-panel-offline-amd64.zip", urls.getString("offlineAmd64"));
        assertEquals(versionedBase + "flux-panel-offline-arm64.zip", urls.getString("offlineArm64"));
    }

    @Test
    void onlyNodesFromVersion126SupportSetProxy() {
        assertTrue(NodeServiceImpl.supportsProxy("1.2.6"));
        assertTrue(NodeServiceImpl.supportsProxy("1.2.6.20261202T071530Z"));
        assertTrue(NodeServiceImpl.supportsSettingsRevision("1.2.9.20261202T071530Z"));
        assertFalse(NodeServiceImpl.supportsSettingsRevision("1.2.8.20261202T071530Z"));
        assertTrue(NodeServiceImpl.supportsProxy("1.3.0"));
        assertFalse(NodeServiceImpl.supportsProxy("1.2.5"));
        assertFalse(NodeServiceImpl.supportsProxy(null));
    }

    @Test
    void emptyProxyMeansDirect() {
        assertNull(NodeServiceImpl.validateProxy(null));
        assertNull(NodeServiceImpl.validateProxy(""));
    }

    @Test
    void reconnectSnapshotKeepsRevisionAndAllowsExplicitDirectConnection() {
        String secret = "node-settings-test-fixture";
        String header = AESCrypto.create(secret).encrypt("""
                {"revision":1700000000000,"proxy":"","http":1,"tls":1,"socks":0,"ss":0}
                """);

        NodeSettingsSnapshot snapshot = NodeSettingsSnapshot.decode(header, secret);
        assertNotNull(snapshot);
        assertEquals(1700000000000L, snapshot.revision());
        assertEquals("", snapshot.proxy());
        assertEquals(1, snapshot.tls());
        assertNull(NodeSettingsSnapshot.decode(null, secret));
    }

    @Test
    void acceptsSocks5Addresses() {
        for (String proxy : new String[]{
                "socks5://127.0.0.1:1080",
                "socks5h://proxy.example.com:7890",
                "socks5://user:p%40ss@10.0.0.1:1080",
                "socks5://[2001:db8::1]:1080",
                "ssh://root:pass@10.0.0.1",
                "ssh://root:p%40ss@example.com:2222"}) {
            assertNull(NodeServiceImpl.validateProxy(proxy), proxy);
        }
    }

    @Test
    void rejectsOtherSchemesAndShellMetacharacters() {
        for (String proxy : new String[]{
                "http://127.0.0.1:8080",
                "127.0.0.1:1080",
                "socks5://127.0.0.1",
                "socks5://127.0.0.1:1080; rm -rf /",
                "socks5://127.0.0.1:1080\" && id",
                "socks5://u:p$(id)@127.0.0.1:1080",
                "socks5://127.0.0.1:1080 ",
                "ssh://10.0.0.1",
                "ssh://root@10.0.0.1:22",
                "ssh://root:pass@10.0.0.1:22; id"}) {
            assertNotNull(NodeServiceImpl.validateProxy(proxy), proxy);
        }
    }
}
