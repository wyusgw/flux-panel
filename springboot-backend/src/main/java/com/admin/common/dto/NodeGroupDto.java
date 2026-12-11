package com.admin.common.dto;

import lombok.Data;
import java.util.List;
import javax.validation.constraints.Positive;
import javax.validation.constraints.Size;

import javax.validation.constraints.Max;
import javax.validation.constraints.NotNull;

@Data
public class NodeGroupDto {

    /** 自定义 ID；不传表示自动生成 */
    @Max(value = Integer.MAX_VALUE, message = "分组 ID 不能超过 2147483647")
    private Long id;

    @Size(max = 200)
    private String name;

    private List<@NotNull @Positive Long> nodeIds;
}
