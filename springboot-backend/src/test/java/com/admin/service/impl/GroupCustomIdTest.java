package com.admin.service.impl;

import com.admin.common.dto.UserGroupDto;
import com.admin.common.dto.PackagePlanDto;
import com.admin.common.dto.PackagePlanUpdateDto;
import com.admin.mapper.PackagePlanMapper;
import com.admin.common.dto.NodeGroupDto;
import com.admin.common.dto.NodeGroupUpdateDto;
import com.admin.mapper.NodeGroupMapper;
import com.admin.mapper.NodeGroupRelationMapper;
import com.admin.mapper.NodeMapper;
import com.admin.service.NodeService;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import com.admin.entity.UserGroup;
import com.admin.mapper.UserGroupMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.defaults.DefaultSqlSession;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** 添加用户组时可以自定义 ID，且必须是正数、不能重复；不传时自动生成 */
class GroupCustomIdTest {

    private UserGroupServiceImpl userGroups;
    private NodeGroupServiceImpl nodeGroups;
    private PackagePlanServiceImpl plans;

    @BeforeEach
    void setUp() throws Exception {
        DataSource ds = new DriverManagerDataSource("jdbc:h2:mem:groupid" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            String schema = Files.readString(Path.of("..", "database", "install.sql"));
            for (String table : List.of("node_group", "node_group_relation")) {
                int start = schema.indexOf("CREATE TABLE IF NOT EXISTS `" + table + "`");
                s.execute(schema.substring(start, schema.indexOf(" ENGINE=", start)));
            }
            int start = schema.indexOf("CREATE TABLE `package_plan`");
            s.execute(schema.substring(start, schema.indexOf(" ENGINE=", start))
                    .replace("`id` int(10) NOT NULL", "`id` INT AUTO_INCREMENT PRIMARY KEY"));
            s.execute("CREATE TABLE node (id INT PRIMARY KEY, name VARCHAR(100))");
            s.execute("INSERT INTO node VALUES (1,'A'), (2,'B')");
            s.execute("CREATE TABLE user_group (id BIGINT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(100), sort INT, created_time BIGINT, updated_time BIGINT, status INT)");
        }
        MybatisConfiguration cfg = new MybatisConfiguration();
        cfg.setEnvironment(new Environment("t", new JdbcTransactionFactory(), ds));
        cfg.addMapper(UserGroupMapper.class);
        cfg.addMapper(NodeGroupMapper.class);
        cfg.addMapper(NodeGroupRelationMapper.class);
        cfg.addMapper(NodeMapper.class);
        cfg.addMapper(PackagePlanMapper.class);
        GlobalConfig global = GlobalConfigUtils.defaults();
        GlobalConfigUtils.setGlobalConfig(cfg, global);
        MybatisSqlSessionFactoryBean bean = new MybatisSqlSessionFactoryBean();
        bean.setDataSource(ds);
        bean.setConfiguration(cfg);
        bean.setGlobalConfig(global);
        SqlSessionFactory factory = bean.getObject();
        SqlSession session = new org.mybatis.spring.SqlSessionTemplate(factory);

        nodeGroups = new NodeGroupServiceImpl();
        ReflectionTestUtils.setField(nodeGroups, "packagePlanMapper", session.getMapper(PackagePlanMapper.class));
        ReflectionTestUtils.setField(nodeGroups, "baseMapper", session.getMapper(NodeGroupMapper.class));
        ReflectionTestUtils.setField(nodeGroups, "nodeMapper", session.getMapper(NodeMapper.class));
        ReflectionTestUtils.setField(nodeGroups, "nodeGroupRelationMapper", session.getMapper(NodeGroupRelationMapper.class));
        userGroups = new UserGroupServiceImpl();
        ReflectionTestUtils.setField(userGroups, "baseMapper", session.getMapper(UserGroupMapper.class));
        plans = new PackagePlanServiceImpl();
        ReflectionTestUtils.setField(plans, "baseMapper", session.getMapper(PackagePlanMapper.class));
        ReflectionTestUtils.setField(plans, "userGroupService", userGroups);
        ReflectionTestUtils.setField(plans, "nodeGroupMapper", session.getMapper(NodeGroupMapper.class));
    }

    @Test
    void packageNodeGroupSelectionRoundTripsAndCanBeCleared() {
        assertEquals(0, userGroups.createUserGroup(user(3L, "users")).getCode());
        NodeGroupDto group = new NodeGroupDto();
        for (Long id : List.of(5L, 6L)) {
            group.setId(id);
            assertEquals(0, nodeGroups.createNodeGroup(group).getCode());
        }

        PackagePlanDto create = new PackagePlanDto();
        create.setName("plan");
        create.setGroupIds(List.of(3L));
        create.setNodeGroupIds(List.of(5L, 6L, 5L));
        assertEquals(0, plans.createPackagePlan(create).getCode());
        Long planId = plans.list().get(0).getId();
        assertEquals(List.of(5L, 6L), plans.getById(planId).getNodeGroupIds());
        assertEquals(-1, nodeGroups.deleteNodeGroup(6L).getCode());

        PackagePlanUpdateDto edit = new PackagePlanUpdateDto();
        edit.setId(planId);
        edit.setGroupIds(List.of(3L));
        assertEquals(0, plans.updatePackagePlan(edit).getCode());
        assertEquals(List.of(5L, 6L), plans.getById(planId).getNodeGroupIds());
        edit.setNodeGroupIds(List.of(99L));
        assertEquals(-1, plans.updatePackagePlan(edit).getCode());
        assertEquals(List.of(5L, 6L), plans.getById(planId).getNodeGroupIds());
        edit.setGroupIds(List.of());
        edit.setNodeGroupIds(List.of());
        assertEquals(0, plans.updatePackagePlan(edit).getCode());
        assertEquals(List.of(), plans.getById(planId).getNodeGroupIds());
        assertEquals(List.of(), plans.getById(planId).getGroupIds());
        assertEquals(0, nodeGroups.deleteNodeGroup(6L).getCode());
    }

    private static UserGroupDto user(Long id, String name) {
        UserGroupDto dto = new UserGroupDto();
        dto.setId(id);
        dto.setName(name);
        return dto;
    }

    @Test
    @SuppressWarnings("unchecked")
    void nodeMembershipsSurviveInvalidEditsAndDeletingAnotherGroup() {
        NodeGroupDto group = new NodeGroupDto();
        group.setNodeIds(List.of(1L, 2L, 2L));
        group.setId(5L);
        assertEquals(0, nodeGroups.createNodeGroup(group).getCode());
        group.setId(6L);
        assertEquals(0, nodeGroups.createNodeGroup(group).getCode());

        NodeGroupUpdateDto edit = new NodeGroupUpdateDto();
        edit.setId(5L);
        edit.setNodeIds(List.of(1L, 99L));
        assertEquals(-1, nodeGroups.updateNodeGroup(edit).getCode());
        assertEquals(0, nodeGroups.deleteNodeGroup(6L).getCode());
        List<java.util.Map<String, Object>> groups =
                (List<java.util.Map<String, Object>>) nodeGroups.getAllNodeGroups().getData();
        assertEquals(List.of(1L, 2L), groups.get(0).get("nodeIds"));
        assertEquals(2, groups.get(0).get("nodeCount"));

        edit.setNodeIds(List.of());
        assertEquals(0, nodeGroups.updateNodeGroup(edit).getCode());
        groups = (List<java.util.Map<String, Object>>) nodeGroups.getAllNodeGroups().getData();
        assertEquals(0, groups.get(0).get("nodeCount"));
        assertEquals(2, ((List<?>) nodeGroups.listNodes().getData()).size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void probeReturnsOnlyGroupsAndMembersVisibleToTheViewer() {
        NodeGroupDto group = new NodeGroupDto();
        group.setName("shared");
        group.setNodeIds(List.of(1L, 2L));
        assertEquals(0, nodeGroups.createNodeGroup(group).getCode());
        group.setName("private");
        group.setNodeIds(List.of(2L));
        assertEquals(0, nodeGroups.createNodeGroup(group).getCode());

        NodeService nodes = mock(NodeService.class);
        when(nodes.getVisibleNodeIds(7)).thenReturn(Set.of(1L), Set.of());
        ReflectionTestUtils.setField(nodeGroups, "nodeService", nodes);
        MockHttpServletRequest request = new MockHttpServletRequest();
        String payload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"role_id\":1,\"sub\":7}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        request.addHeader("Authorization", "test." + payload + ".test");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            List<Map<String, Object>> visible = (List<Map<String, Object>>) nodeGroups.listProbeGroups().getData();
            assertEquals(1, visible.size());
            assertEquals("shared", visible.get(0).get("name"));
            assertEquals(List.of(1L), visible.get(0).get("nodeIds"));
            assertEquals(1, visible.get(0).get("nodeCount"));
            assertEquals(List.of(), nodeGroups.listProbeGroups().getData());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    void userGroupUsesTheGivenId() {
        assertEquals(0, userGroups.createUserGroup(user(500L, "a")).getCode());
        UserGroup saved = userGroups.getById(500L);
        assertNotNull(saved);
        assertEquals("a", saved.getName());
    }

    @Test
    void userGroupIdIsGeneratedWhenOmitted() {
        assertEquals(0, userGroups.createUserGroup(user(null, "auto")).getCode());
        assertEquals(1, userGroups.list().size());
    }

    @Test
    void userGroupRejectsDuplicateAndNonPositiveIds() {
        assertEquals(0, userGroups.createUserGroup(user(7L, "a")).getCode());
        assertEquals(-1, userGroups.createUserGroup(user(7L, "b")).getCode());
        assertEquals(-1, userGroups.createUserGroup(user(0L, "c")).getCode());
        assertEquals(-1, userGroups.createUserGroup(user(-3L, "d")).getCode());
        assertEquals(1, userGroups.list().size());
    }
}
