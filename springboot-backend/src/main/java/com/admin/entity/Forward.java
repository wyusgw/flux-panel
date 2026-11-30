package com.admin.entity;

import java.io.Serializable;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * <p>
 * 
 * </p>
 *
 * @author QAQ
 * @since 2025-06-03
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class Forward extends BaseEntity{

    private static final long serialVersionUID = 1L;

    private Integer userId;

    private String userName;

    private String name;

    /**
     * 隧道 ID。设备组模式不创建 Tunnel 记录，因此此字段为 null。
     */
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Integer tunnelId;

    private Integer inPort;

    private Integer outPort;

    private String remoteAddr;

    private String interfaceName;

    private String strategy;

    /**
     * 各目标地址的权重（与远程地址按顺序对应，逗号分隔的正整数），随机、轮询策略按权重分配流量；留空表示不加权
     */
    private String weights;

    private Long inFlow;

    private Long outFlow;

    private Long lastFlowResetAt;

    private Integer inx;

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
     * 入口设备组ID（与 tunnelId 二选一；设备组模式在内存中解析等效隧道）
     */
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long inDeviceGroupId;

    /**
     * 出口设备组ID（可为空，表示直接端口转发，不经过出口设备）。
     * 必须显式声明 IGNORED 更新策略：MyBatis-Plus 默认 UPDATE 会跳过 null 字段，
     * 否则从"入口+出口"改回纯端口转发（出口设为 null）时，数据库里的旧值永远不会被清空。
     */
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private Long outDeviceGroupId;

    /**
     * 故障转移：实际部署的备用出口节点 ID（英文逗号分隔，按优先级）。
     * 创建/更新规则时按出口设备组的故障转移组解析并记录，暂停、恢复、删除按它处理，
     * 不受之后修改故障转移组设置的影响；为空表示没有备用出口
     */
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String backupOutNodeIds;

    /**
     * 链式出口：实际部署的路径（JSON 数组，按跳序，每一跳的节点 ID、设备组 ID、端口、协议，见 {@link com.admin.common.utils.ChainExit}）。
     * 出口是链式出口设备组时，创建/更新规则时按链式出口当时的配置解析并分配端口后记录，暂停、恢复、删除、重新推送都按它处理，
     * 不受之后修改链式出口配置的影响；第 1 跳的端口与 outPort 相同。不是链式出口时为空
     */
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String chainHops;

    /** 普通出口实际部署的协议，用于切换失败时恢复旧路径。 */
    @TableField(updateStrategy = FieldStrategy.IGNORED)
    private String exitProtocol;

    private Boolean deviceConfigSynced;

    /**
     * 规则限速（Mbps，0 为不限速；与套餐用户限速、管理员指派的限速取较严格值）
     */
    private Integer speedLimit;

}
