package com.admin.service;

import com.admin.common.dto.ManualEntryDto;
import com.admin.common.lang.R;
import com.admin.entity.Order;
import com.admin.entity.User;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

public interface OrderService extends IService<Order> {

    /**
     * 自助购买套餐（使用钱包余额结算）
     * @param packageId 套餐ID
     * @param redeemCode 兑换码（可为空）
     * @return 结果
     */
    R purchasePackage(Long packageId, String redeemCode, String requestId, String renewalState, String previousOrderNo);

    /**
     * 购买/续费套餐的核心逻辑，不依赖 JWT 上下文（供自动续费等定时任务直接调用）
     * @param user 目标用户（调用方已解析好，不从 JWT 读取）
     * @param packageId 套餐ID
     * @param redeemCode 兑换码（可为空）
     * @return 结果
     */
    R purchasePackageForUser(User user, Long packageId, String redeemCode);

    /** 执行购买队列任务；同一任务重放时只创建一笔订单。 */
    R purchasePackageForTask(Long taskId, User user, Long packageId, String redeemCode, String requestId,
                             String renewalState, String previousOrderNo);

    /** 自动续费在用户记录锁内复核资格，实际扣款时返回金额。 */
    R renewPackageForUser(Long userId, Long packageId, Long expectedExpiry, boolean exhaustedTraffic);

    /**
     * 仅凭兑换码兑换套餐：根据兑换码反查其绑定的套餐后按该套餐结算
     * @param redeemCode 兑换码
     * @return 结果
     */
    R redeemCode(String redeemCode, String requestId, String previousOrderNo);

    /**
     * 获取当前登录用户自己的订单列表（"我的订单"页专用，无论角色，仅返回本人订单）
     * @return 结果
     */
    R getOrders();

    /**
     * 管理员查看全部用户的订单列表（"订单管理"页专用）
     * @return 结果
     */
    R getAllOrdersForAdmin();

    R getInviteRecords();

    R previewInviteRecord(ManualEntryDto dto);

    R createInviteRecord(ManualEntryDto dto);

    R archiveInviteRecords(List<Long> ids);

    R previewManualOrder(ManualEntryDto dto);

    /** 确认预览后，同一事务内调整钱包并保存凭证。 */
    R manualCreateOrder(ManualEntryDto dto);

    /**
     * 管理员批量删除订单
     * @param ids 订单ID列表
     * @return 结果
     */
    R batchDeleteOrders(List<Long> ids);

    /**
     * 管理员手动更改订单状态（待支付/已完成/已取消）。
     * 若目标订单为充值类型且从"待支付"改为"已完成"，会一并完成钱包加值（与支付网关回调等效）；
     * 其余方向的变更仅更新状态字段，不会自动增减用户余额或回滚已发放的套餐权益。
     * @param id 订单ID
     * @param orderStatus 目标状态（0-待支付，1-已完成，2-已取消）
     * @return 结果
     */
    R updateOrderStatus(Long id, Integer orderStatus);
}
