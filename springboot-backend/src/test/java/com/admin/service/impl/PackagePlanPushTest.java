package com.admin.service.impl;

import com.admin.common.dto.PackagePlanDto;
import com.admin.common.dto.PackagePlanUpdateDto;
import com.admin.common.lang.R;
import com.admin.entity.Forward;
import com.admin.entity.PackagePlan;
import com.admin.entity.User;
import com.admin.entity.UserGroup;
import com.admin.mapper.UserMapper;
import com.admin.service.ForwardService;
import com.admin.service.UserGroupService;
import com.admin.service.UserService;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 推送套餐更新：把套餐的流量、用户组、规则数、限速推送给持有该套餐的用户
 */
class PackagePlanPushTest {

    private PackagePlanServiceImpl service;
    private UserService users;
    private UserGroupService groups;
    private ForwardService forwards;
    private UserMapper userMapper;

    @BeforeEach
    void setUp() {
        service = spy(new PackagePlanServiceImpl());
        users = mock(UserService.class);
        groups = mock(UserGroupService.class);
        forwards = mock(ForwardService.class);
        userMapper = mock(UserMapper.class);
        when(users.getBaseMapper()).thenReturn(userMapper);
        ReflectionTestUtils.setField(service, "userService", users);
        ReflectionTestUtils.setField(service, "userGroupService", groups);
        ReflectionTestUtils.setField(service, "forwardService", forwards);
        when(groups.getById(3L)).thenReturn(new UserGroup());
    }

    private PackagePlan plan(String type, long traffic, int maxRules) {
        PackagePlan plan = new PackagePlan();
        plan.setId(7L);
        plan.setType(type);
        plan.setTraffic(traffic);
        plan.setMaxRules(maxRules);
        plan.setGroupId(3L);
        return plan;
    }

    private User user(long id) {
        User user = new User();
        user.setId(id);
        return user;
    }

    @SuppressWarnings("unchecked")
    private String pushedSql() {
        ArgumentCaptor<Wrapper<User>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(userMapper).update(eq(null), captor.capture());
        return ((UpdateWrapper<User>) captor.getValue()).getSqlSet();
    }

    @Test
    void storesConnectionLimitsOnCreate() {
        PackagePlanDto dto = new PackagePlanDto();
        dto.setType(PackagePlan.TYPE_TRAFFIC);
        dto.setUserIpLimit(3);
        dto.setUserConnLimit(20);
        doReturn(true).when(service).save(any(PackagePlan.class));

        assertEquals(0, service.createPackagePlan(dto).getCode());
        ArgumentCaptor<PackagePlan> saved = ArgumentCaptor.forClass(PackagePlan.class);
        verify(service).save(saved.capture());
        assertEquals(3, saved.getValue().getUserIpLimit());
        assertEquals(20, saved.getValue().getUserConnLimit());
    }

    @Test
    void omittedLimitsStayIntactAndExplicitZeroRefreshesRunningRules() {
        PackagePlan existing = plan(PackagePlan.TYPE_TRAFFIC, 100, 8);
        existing.setGroupId(0L);
        existing.setUserIpLimit(2);
        existing.setUserConnLimit(30);
        doReturn(existing).when(service).lockPlan(7L);
        doReturn(true).when(service).updateById(any(PackagePlan.class));
        when(users.list(any(Wrapper.class))).thenReturn(Collections.singletonList(user(8)));
        PackagePlanUpdateDto dto = new PackagePlanUpdateDto();
        dto.setId(7L);
        dto.setType(PackagePlan.TYPE_TRAFFIC);

        assertEquals(0, service.updatePackagePlan(dto).getCode());
        assertEquals(2, existing.getUserIpLimit());
        assertEquals(30, existing.getUserConnLimit());
        verify(forwards, never()).refreshLimitsAfterCommit(any());

        dto.setUserIpLimit(0);
        assertEquals(0, service.updatePackagePlan(dto).getCode());
        assertEquals(0, existing.getUserIpLimit());
        assertEquals(30, existing.getUserConnLimit());
        verify(forwards).refreshLimitsAfterCommit(Collections.singletonList(8));

        dto.setUserConnLimit(40);
        assertEquals(0, service.updatePackagePlan(dto).getCode());
        assertEquals(40, existing.getUserConnLimit());
        verify(forwards, org.mockito.Mockito.times(2)).refreshLimitsAfterCommit(Collections.singletonList(8));
    }

    @Test
    void combinesConnectionLimitsIndependentlyWithoutOverwritingRule() {
        Forward rule = new Forward();
        PackagePlan plan = new PackagePlan();
        assertFalse(ForwardServiceImpl.ConnectionLimits.resolve(rule, plan).enabled());
        plan.setUserConnLimit(100);
        plan.setUserIpLimit(4);
        assertEquals(new ForwardServiceImpl.ConnectionLimits(100, 4),
                ForwardServiceImpl.ConnectionLimits.resolve(rule, plan));

        rule.setConnLimit(30);
        rule.setIpLimit(10);
        assertEquals(new ForwardServiceImpl.ConnectionLimits(30, 4),
                ForwardServiceImpl.ConnectionLimits.resolve(rule, plan));
        assertEquals(new ForwardServiceImpl.ConnectionLimits(30, 10),
                ForwardServiceImpl.ConnectionLimits.resolve(rule, null));

        rule.setConnLimit(0);
        plan.setUserIpLimit(0);
        assertEquals(new ForwardServiceImpl.ConnectionLimits(100, 10),
                ForwardServiceImpl.ConnectionLimits.resolve(rule, plan));
    }

    @Test
    void pushesOnlyTheChosenFieldsToHoldersOfThePlan() {
        doReturn(plan(PackagePlan.TYPE_MONTHLY, 0, 8)).when(service).getById(7L);
        when(users.list(any(Wrapper.class))).thenReturn(Arrays.asList(user(1), user(2)));
        when(userMapper.update(eq(null), any(Wrapper.class))).thenReturn(2);

        R result = service.pushPackagePlanToUsers(7L, true, false, true, false);

        assertEquals(0, result.getCode());
        assertEquals(2, result.getData());
        String sql = pushedSql();
        assertTrue(sql.contains("flow="));
        assertTrue(sql.contains("num="));
        assertFalse(sql.contains("group_id"));
        // 不清零已用流量
        assertFalse(sql.contains("in_flow"));
        verify(forwards, never()).refreshLimitsAfterCommit(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void unlimitedTrafficAndRulesAreWrittenAsTheUnlimitedMarker() {
        doReturn(plan(PackagePlan.TYPE_TRAFFIC, 0, 0)).when(service).getById(7L);
        when(users.list(any(Wrapper.class))).thenReturn(Collections.singletonList(user(1)));
        when(userMapper.update(eq(null), any(Wrapper.class))).thenReturn(1);

        service.pushPackagePlanToUsers(7L, true, false, true, false);

        ArgumentCaptor<Wrapper<User>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(userMapper).update(eq(null), captor.capture());
        UpdateWrapper<User> wrapper = (UpdateWrapper<User>) captor.getValue();
        assertTrue(wrapper.getParamNameValuePairs().values().stream().filter(v -> Long.valueOf(99999L).equals(v)).count() >= 2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void limitsOnlyRefreshesRunningRulesWithoutWritingUsers() {
        doReturn(plan(PackagePlan.TYPE_MONTHLY, 10, 8)).when(service).getById(7L);
        when(users.list(any(Wrapper.class))).thenReturn(Arrays.asList(user(1), user(2)));

        service.pushPackagePlanToUsers(7L, false, false, false, true);

        verify(userMapper, never()).update(any(), any(Wrapper.class));
        ArgumentCaptor<Collection<Integer>> ids = ArgumentCaptor.forClass(Collection.class);
        verify(forwards).refreshLimitsAfterCommit(ids.capture());
        assertEquals(Arrays.asList(1, 2), ids.getValue());
    }

    @Test
    void aGroupOnlyPushAlsoRechecksTheExistingRules() {
        doReturn(plan(PackagePlan.TYPE_MONTHLY, 10, 8)).when(service).getById(7L);
        when(users.list(any(Wrapper.class))).thenReturn(Collections.singletonList(user(1)));
        when(userMapper.update(eq(null), any(Wrapper.class))).thenReturn(1);

        assertEquals(0, service.pushPackagePlanToUsers(7L, false, true, false, false).getCode());

        assertTrue(pushedSql().contains("group_id="));
        verify(forwards, never()).refreshLimitsAfterCommit(any());
    }

    @Test
    void reportsNoWriteAsFailureAndCountsOnlyUpdatedHolders() {
        doReturn(plan(PackagePlan.TYPE_MONTHLY, 10, 8)).when(service).getById(7L);
        when(users.list(any(Wrapper.class))).thenReturn(Arrays.asList(user(1), user(2)));
        when(userMapper.update(eq(null), any(Wrapper.class))).thenReturn(0, 1);

        assertEquals(-1, service.pushPackagePlanToUsers(7L, true, false, false, true).getCode());
        verify(forwards, never()).refreshLimitsAfterCommit(any());
        assertEquals(1, service.pushPackagePlanToUsers(7L, true, false, false, false).getData());
    }

    @Test
    void rejectsStackPacksAndEmptySelections() {
        doReturn(plan(PackagePlan.TYPE_TRAFFIC_STACK, 10, 0)).when(service).getById(7L);
        assertEquals("可叠加流量包不作为用户的套餐，没有可推送的用户", service.pushPackagePlanToUsers(7L, true, false, false, false).getMsg());

        doReturn(plan(PackagePlan.TYPE_MONTHLY, 10, 0)).when(service).getById(7L);
        assertEquals("请选择要推送的内容", service.pushPackagePlanToUsers(7L, false, false, false, false).getMsg());
        verify(userMapper, never()).update(any(), any(Wrapper.class));
    }

    @Test
    void noHoldersMeansNothingIsWritten() {
        doReturn(plan(PackagePlan.TYPE_MONTHLY, 10, 0)).when(service).getById(7L);
        when(users.list(any(Wrapper.class))).thenReturn(Collections.emptyList());

        assertEquals(0, service.pushPackagePlanToUsers(7L, true, true, true, true).getData());
        verify(userMapper, never()).update(any(), any(Wrapper.class));
        verify(forwards, never()).refreshLimitsAfterCommit(any());
    }
}
