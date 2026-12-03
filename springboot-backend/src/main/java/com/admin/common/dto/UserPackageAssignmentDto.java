package com.admin.common.dto;

import lombok.Data;
import javax.validation.constraints.NotNull;

@Data
public class UserPackageAssignmentDto {
    @NotNull
    private Long id;
    @NotNull
    private Long packageId;
    private boolean flow;
    private boolean group;
    private boolean rules;
    private boolean expiry;
    private boolean limits;
    private Long expectedExpTime;
}
