package com.admin.common.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;

@Data
public class NodeUpdateDto {

    @NotNull(message = "节点ID不能为空")
    private Long id;

    @NotBlank(message = "节点名称不能为空")
    private String name;

    /** 连接地址，留空时默认使用 serverIp */
    private String ip;

    /** 兼容旧客户端：省略时保留原值，空字符串表示使用连接来源地址。 */
    private String serverIp;

    @NotNull(message = "起始端口不能为空")
    @Min(value = 1, message = "起始端口必须大于0")
    @Max(value = 65535, message = "起始端口不能超过65535")
    private Integer portSta;

    @NotNull(message = "结束端口不能为空")
    @Min(value = 1, message = "结束端口必须大于0")
    @Max(value = 65535, message = "结束端口不能超过65535")
    private Integer portEnd;

    private String portRanges;

    private Integer http;
    private Integer tls;
    private Integer socks;
    private Integer ss;

    /** 节点连接面板使用的 SOCKS5 代理；不传（null）表示不修改，传空字符串表示改为直连 */
    private String proxy;

} 