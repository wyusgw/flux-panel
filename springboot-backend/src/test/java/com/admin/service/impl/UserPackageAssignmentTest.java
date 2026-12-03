package com.admin.service.impl;

import com.admin.common.dto.UserPackageAssignmentDto;
import com.admin.entity.PackagePlan;
import com.admin.entity.User;
import com.admin.service.ForwardService;
import com.admin.service.PackagePlanService;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class UserPackageAssignmentTest {
    private final UserServiceImpl service = spy(new UserServiceImpl());
    private final ForwardService forwards = mock(ForwardService.class);
    private final UserPackageAssignmentDto assignment = new UserPackageAssignmentDto();
    private final User user = new User();

    @BeforeEach
    void setUp() {
        PackagePlanService plans = mock(PackagePlanService.class);
        ReflectionTestUtils.setField(service, "packagePlanService", plans);
        ReflectionTestUtils.setField(service, "forwardService", forwards);
        PackagePlan plan = new PackagePlan();
        plan.setId(6L);
        plan.setType(PackagePlan.TYPE_DAILY);
        plan.setDurationDays(1);
        plan.setTraffic(100L);
        when(plans.lockPlan(6L)).thenReturn(plan);
        user.setId(2L);
        user.setPackageId(5L);
        user.setRoleId(1);
        doReturn(user).when(service).getOne(any(Wrapper.class));
        doReturn(true).when(service).update(any(Wrapper.class));
        assignment.setId(2L);
        assignment.setPackageId(6L);
    }

    @Test
    void assigningOnlyThePlanWritesOnlyItsIdAndTimestamp() {
        assertEquals(0, service.assignPackage(assignment).getCode());
        ArgumentCaptor<UpdateWrapper<User>> changes = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(service).update(changes.capture());
        String columns = changes.getValue().getSqlSet().replaceAll("=[^,]+", "");
        assertEquals("package_id,updated_time", columns);
        verify(forwards).refreshLimitsAfterCommit(List.of(2));
    }

    @Test
    void appliesRequestedFlowAndRulesFromLockedPlan() {
        assignment.setFlow(true);
        assignment.setRules(true);
        assertEquals(0, service.assignPackage(assignment).getCode());
        ArgumentCaptor<UpdateWrapper<User>> changes = ArgumentCaptor.forClass(UpdateWrapper.class);
        verify(service).update(changes.capture());
        assertTrue(changes.getValue().getSqlSet().contains("flow="));
        assertTrue(changes.getValue().getSqlSet().contains("num="));
        assertTrue(changes.getValue().getParamNameValuePairs().containsValue(100L));
        assertTrue(changes.getValue().getParamNameValuePairs().containsValue(User.UNLIMITED_RULES));
    }

    @Test
    void staleExpiryBlocksTheWholeAssignment() {
        assignment.setExpiry(true);
        assignment.setExpectedExpTime(100L);
        user.setExpTime(200L);
        assertNotEquals(0, service.assignPackage(assignment).getCode());
        verify(service, never()).update(any(Wrapper.class));
        verifyNoInteractions(forwards);
    }
}
