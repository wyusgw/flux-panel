package com.admin.common.dto;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import lombok.Data;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Min;
import javax.validation.constraints.Max;
import javax.validation.constraints.DecimalMin;
import javax.validation.constraints.Digits;
import javax.validation.constraints.DecimalMax;
import java.math.BigDecimal;

@Data
public class TunnelUpdateDto {
    
    @NotNull(message = "隧道ID不能为空")
    private Long id;

    @Min(1)
    @Max(2)
    private Integer type;
    private Long inNodeId;
    private Long outNodeId;
    
    @NotBlank(message = "隧道名称不能为空")
    private String name;
    
    @NotNull(message = "流量计算类型不能为空")
    private Integer flow;
    
    // 流量倍率
    @DecimalMin(value = "0.1", message = "流量倍率不能小于0.1")
    @Digits(integer = 3, fraction = 1, message = "流量倍率最多支持一位小数")
    @DecimalMax(value = "100.0", message = "流量倍率不能大于100.0")
    private BigDecimal trafficRatio;

    public void setTrafficRatio(BigDecimal trafficRatio) {
        this.trafficRatio = trafficRatio == null ? null : trafficRatio.stripTrailingZeros();
    }

    @NotBlank
    private String protocol;

    // TCP监听地址
    @NotBlank
    private String tcpListenAddr;
    
    // UDP监听地址
    @NotBlank
    private String udpListenAddr;

    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String interfaceName;
} 