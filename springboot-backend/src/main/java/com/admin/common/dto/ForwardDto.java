package com.admin.common.dto;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import lombok.Data;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Min;
import javax.validation.constraints.Max;
import javax.validation.constraints.Pattern;

@Data
public class ForwardDto {
    public static final String STRATEGY_PATTERN = "(?:fifo|round|rand|hash|leastconn|rr|random|ha|lc)?";

    @NotBlank(message = "转发名称不能为空")
    private String name;

    /**
     * 目标用户ID：仅管理员可用，代该用户创建转发规则（用户管理页"管理转发规则"入口）；
     * 普通用户忽略该字段，规则归属始终是自己
     */
    private Integer userId;

    // 隧道ID：与 inDeviceGroupId 二选一（提供入口/出口设备组时，由后台自动解析/创建隧道）
    private Integer tunnelId;

    @NotBlank(message = "远程地址不能为空")
    private String remoteAddr;

    @Pattern(regexp = ForwardDto.STRATEGY_PATTERN, message = "不支持的负载均衡策略")
    private String strategy;

    /** 各目标地址的权重（逗号分隔，与远程地址按顺序对应），留空表示不加权 */
    private String weights;
    
    /**
     * 入口端口（可选，为空时自动分配）
     */
    @Min(value = 1, message = "端口号不能小于1")
    @Max(value = 65535, message = "端口号不能大于65535")
    private Integer inPort;

    private String interfaceName;

    /**
     * 分组ID（未分组为空）
     */
    private Long groupId;

    /**
     * 接受 Proxy Protocol（0-关闭，1-开启 TCP）
     */
    private Integer acceptProxyProtocol;

    /**
     * 发送 Proxy Protocol（0-关闭，1-v1 TCP，2-v2 TCP，3-v2 TCP+UDP）
     */
    private Integer sendProxyProtocol;

    /**
     * 单 IP 连接数限制（0 为不限制）
     */
    private Integer ipLimit;

    /**
     * 总连接数限制（0 为不限制）
     */
    private Integer connLimit;

    /**
     * 入口设备组ID（与 tunnelId 二选一）
     */
    private Long inDeviceGroupId;

    /**
     * 出口设备组ID（可为空，表示直接端口转发）
     */
    private Long outDeviceGroupId;

    /**
     * 规则限速（Mbps，0 为不限速）
     */
    private Integer speedLimit;

    private Boolean startPaused;

    @Pattern(regexp = "[0-9a-f]{32}", message = "导入请求标识格式无效")
    private String importRequestId;

}
