package com.admin.service.impl;

import com.admin.common.dto.UserPackageDto;
import com.admin.entity.User;
import com.admin.entity.UserGroup;
import com.admin.service.UserGroupService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserProfileGroupTest {
    @Test
    void preservesMembershipOrderAndUsesIdsForUnnamedOrDeletedGroups() {
        User user = new User();
        user.assignGroups(List.of(8L, 2L, 7L, 6L, 5L));
        UserGroupService groups = mock(UserGroupService.class);
        when(groups.listByIds(user.getGroupIds())).thenReturn(List.of(
                group(2L, "Taipei"), group(5L, ""), group(6L, " \u00a0\u200b"), group(8L, null)));
        UserServiceImpl service = new UserServiceImpl();
        ReflectionTestUtils.setField(service, "userGroupService", groups);

        UserPackageDto.UserInfoDto info = ReflectionTestUtils.invokeMethod(service, "buildUserInfoDto", user);
        assertEquals("#8、Taipei、#7、#6、#5", info.getGroupName());
    }

    private UserGroup group(long id, String name) {
        UserGroup group = new UserGroup();
        group.setId(id);
        group.setName(name);
        return group;
    }
}
