package com.admin.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

@Data
@EqualsAndHashCode(callSuper = true)
public abstract class UserGroupMembership extends BaseEntity {
    /** 第一组沿用旧字段，旧数据无需回填。 */
    private Long groupId;
    @JsonIgnore
    private String additionalGroupIds;

    public List<Long> getGroupIds() {
        List<Long> ids = new ArrayList<>();
        if (groupId == null || groupId <= 0) return ids;
        ids.add(groupId);
        if (additionalGroupIds != null && !additionalGroupIds.isEmpty()) {
            for (String value : additionalGroupIds.split(",")) ids.add(Long.valueOf(value));
        }
        return ids;
    }

    public void assignGroups(List<Long> ids) {
        groupId = ids.get(0);
        additionalGroupIds = ids.stream().skip(1).map(String::valueOf).collect(Collectors.joining(","));
    }
}
