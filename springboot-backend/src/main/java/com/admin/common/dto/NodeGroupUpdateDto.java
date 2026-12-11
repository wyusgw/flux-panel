package com.admin.common.dto;

import lombok.Data;
import java.util.List;
import javax.validation.constraints.Positive;
import javax.validation.constraints.Size;

import javax.validation.constraints.NotNull;

@Data
public class NodeGroupUpdateDto {

    @NotNull(message = "节点组ID不能为空")
    private Long id;

    @Size(max = 200)
    private String name;

    private List<@NotNull @Positive Long> nodeIds;
}
