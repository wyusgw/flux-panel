package com.admin.common.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Digits;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Pattern;

import java.math.BigDecimal;

@Data
public class PackagePlanUpdateDto {

    @NotNull(message = "套餐ID不能为空")
    private Long id;

    @NotBlank(message = "套餐名称不能为空")
    private String name;

    @javax.validation.constraints.Size(max = 1000, message = "套餐说明最多 1000 个字符")
    private String description;

    private String type;

    private Long groupId;
    private java.util.List<Long> groupIds;
    private java.util.List<Long> nodeGroupIds;

    @NotNull(message = "可用流量不能为空")
    @javax.validation.constraints.Digits(integer = 10, fraction = 2, message = "可用流量最多支持两位小数")
    private BigDecimal traffic;

    /**
     * 时长倍数：月付为月数，日付为天数；不限时流量包不使用
     */
    private Integer durationDays;

    @JsonSetter(nulls = Nulls.SKIP)
    private Integer maxRules = 0;

    @NotNull(message = "价格不能为空")
    @Min(value = 0, message = "价格不能小于 0")
    @Digits(integer = 8, fraction = 2, message = "价格最多 8 位整数、2 位小数")
    private BigDecimal price;

    private Integer hidden;

    private Integer sort;

    /**
     * 套餐用户限速（Mbps，0 为不限速）
     */
    private Integer userSpeedLimit;

    @Min(value = 0, message = "用户 IP 限制不能小于 0")
    private Integer userIpLimit;

    @Min(value = 0, message = "用户连接数限制不能小于 0")
    private Integer userConnLimit;

    /**
     * 套餐流量重置日（-1 沿用用户当前设置，0 不重置，1-31 每月第几日）
     */
    @Min(value = -1, message = "流量重置日不合法")
    @Max(value = 31, message = "流量重置日不合法")
    private Long flowResetTime;

    /**
     * 套餐流量重置时刻（HH:mm），留空按 00:00 处理
     */
    @Pattern(regexp = "^$|^([01]\\d|2[0-3]):[0-5]\\d$", message = "流量重置时刻格式应为 HH:mm")
    private String flowResetClock;
}
