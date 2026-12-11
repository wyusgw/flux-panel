package com.admin.service.impl;

import com.admin.entity.InviteCode;
import com.admin.entity.ViteConfig;
import com.admin.common.dto.RegisterDto;
import com.admin.service.InviteTelegramVerification;
import com.admin.service.ViteConfigService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import com.admin.mapper.InviteCodeMapper;
import com.admin.mapper.UserMapper;
import org.junit.jupiter.api.BeforeEach;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class InviteCodeLifecycleTest {
    private JdbcTemplate jdbc;
    private InviteCodeServiceImpl service;
    private UserMapper users;

    @BeforeEach
    void setUp() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:invite" + System.nanoTime()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER", "sa", "");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE `user` (id bigint PRIMARY KEY)");
        jdbc.update("INSERT INTO `user` VALUES (42)");
        jdbc.execute("CREATE TABLE invite_code (id bigint PRIMARY KEY, code varchar(100), inviter_id bigint,"
                + " uses_remaining int, created_time bigint, updated_time bigint, status int)");
        jdbc.update("INSERT INTO invite_code(id,code,inviter_id,uses_remaining,status) VALUES(1,'abc',42,1,1)");
        var config = new MybatisConfiguration();
        config.addMapper(InviteCodeMapper.class);
        config.addMapper(UserMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(config);
        service = new InviteCodeServiceImpl();
        var session = new SqlSessionTemplate(factory.getObject());
        ReflectionTestUtils.setField(service, "baseMapper", session.getMapper(InviteCodeMapper.class));
        users = session.getMapper(UserMapper.class);
        ReflectionTestUtils.setField(service, "userMapper", users);
    }

    @Test
    void checksStatusAgainAtConsumptionAndPreservesInviter() {
        InviteCode validated = service.validateInviteCode(" abc ");

        assertEquals(42L, validated.getInviterId());
        jdbc.update("UPDATE invite_code SET status=0 WHERE id=1");
        assertNull(service.validateInviteCode("abc"));
        assertFalse(service.consumeInviteCode(validated));
        jdbc.update("UPDATE invite_code SET status=1 WHERE id=1");
        assertTrue(service.consumeInviteCode(validated));
        assertFalse(service.consumeInviteCode(validated));
        assertNull(service.validateInviteCode("abc"));
    }

    @Test
    void deletingInviterAfterValidationDoesNotConsumeAUse() {
        InviteCode validated = service.validateInviteCode("abc");
        jdbc.update("DELETE FROM `user` WHERE id=42");
        assertNull(service.validateInviteCode("abc"));
        assertFalse(service.consumeInviteCode(validated));
        assertEquals(1, jdbc.queryForObject("SELECT uses_remaining FROM invite_code WHERE id=1", Integer.class));
    }

    @Test
    void anonymousCodesStillWorkAndReassignmentRequiresNewValidation() {
        InviteCode validated = service.validateInviteCode("abc");
        jdbc.update("UPDATE invite_code SET inviter_id=NULL WHERE id=1");
        assertFalse(service.consumeInviteCode(validated));
        InviteCode anonymous = service.validateInviteCode("abc");
        assertNull(anonymous.getInviterId());
        assertTrue(service.consumeInviteCode(anonymous));
    }

    @Test
    void invitedRegistrationRequiresProofAndBindsTheVerifiedChat() throws Exception {
        jdbc.execute("DROP TABLE `user`");
        String schema = Files.readString(Path.of("..", "database", "install.sql"));
        int start = schema.indexOf("CREATE TABLE `user` (");
        jdbc.execute(schema.substring(start, schema.indexOf(") ENGINE=InnoDB", start))
                .replace("`id` int(10) NOT NULL", "`id` bigint AUTO_INCREMENT PRIMARY KEY") + ")");
        jdbc.update("INSERT INTO `user`(id,user,pwd,role_id,flow,flow_reset_time,num,created_time,status) "
                + "VALUES(42,'inviter','fixture',1,0,0,0,0,1)");
        jdbc.execute("CREATE TABLE invite_telegram_verification(chat_id VARCHAR(32) PRIMARY KEY,code_hash CHAR(64) UNIQUE,expires_at BIGINT)");
        var tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        var verification = new InviteTelegramVerification(jdbc, tx);
        var settings = Map.of("invite_register_policy", "required", "invite_require_telegram", "true", "allow_register", "true");
        var configs = mock(ViteConfigService.class);
        when(configs.getOne(any())).thenAnswer(call -> {
            QueryWrapper<?> query = call.getArgument(0);
            query.getSqlSegment();
            var config = new ViteConfig();
            config.setValue(settings.get(query.getParamNameValuePairs().values().iterator().next()));
            return config;
        });
        var registrations = new UserServiceImpl();
        ReflectionTestUtils.setField(registrations, "baseMapper", users);
        ReflectionTestUtils.setField(registrations, "viteConfigService", configs);
        ReflectionTestUtils.setField(registrations, "inviteCodeService", service);
        ReflectionTestUtils.setField(registrations, "inviteVerification", verification);
        ReflectionTestUtils.setField(registrations, "transactionTemplate", tx);
        var form = new RegisterDto();
        form.setUsername("new-user");
        form.setPassword("fixture");
        form.setConfirmPassword("fixture");
        form.setInviteCode("abc");
        assertNotEquals(0, registrations.register(form).getCode());
        assertEquals(1, service.validateInviteCode("abc").getUsesRemaining());
        verification.issue("101", code -> {
            form.setTelegramBindCode(code);
            return true;
        });
        assertEquals(Boolean.TRUE, registrations.usernameAvailable(" new-user ").getData());
        assertEquals(0, registrations.register(form).getCode());
        assertEquals(Boolean.FALSE, registrations.usernameAvailable("new-user").getData());
        assertEquals("101", jdbc.queryForObject("SELECT telegram_chat_id FROM `user` WHERE inviter_id=42", String.class));
        assertNull(service.validateInviteCode("abc"));
    }
}
