package com.admin.service;

import com.admin.common.dto.RechargeDto;
import com.admin.common.lang.R;

import java.util.Map;

/**
 * <p>
 * 钱包充值 / 支付网关对接服务
 * </p>
 */
public interface RechargeService {

    /**
     * 创建充值订单，返回支付跳转链接
     *
     * @param dto     充值请求（金额、渠道ID）
     * @param baseUrl 当前请求的 scheme://host，用于在渠道未配置回调域名时拼接 notify_url/return_url
     */
    R createRechargeOrder(RechargeDto dto, String baseUrl);

    /**
     * 处理易支付异步通知回调
     *
     * @param params 回调参数
     * @return 必须原样返回给网关的文本（"success" 或 "fail"）
     */
    String handleEpayNotify(Map<String, String> params);

    /** 处理 EPUSDT 异步通知（JSON 请求体），返回是否已成功处理（含重复通知） */
    boolean handleEpusdtNotify(String rawBody);

    /** 处理 TokenPay 异步通知（JSON 请求体），返回是否已成功处理（含重复通知） */
    boolean handleTokenpayNotify(String rawBody);

    /** 处理 Cryptomus Webhook（JSON 请求体），返回是否已成功处理（含重复通知） */
    boolean handleCryptomusNotify(String rawBody);

    /** 处理支付宝当面付异步通知（表单参数），返回是否已成功处理（含重复通知） */
    boolean handleAlipayF2fNotify(Map<String, String> params);

    /** 处理微信支付 Native 回调（APIv3，需请求头中的时间戳、随机串、签名），返回是否已成功处理（含重复通知） */
    boolean handleWechatNativeNotify(String timestamp, String nonce, String signature, String rawBody);

    /** 查询当前用户某笔充值订单的状态，供当面付扫码页轮询 */
    R getRechargeOrderStatus(String orderNo);

    R cancelUnrecoverable(String orderNo);

    R resumeRechargeOrder(String orderNo);

    /**
     * 管理员在"订单管理"页手动将一笔待支付的充值订单标记为已支付：
     * 与网关异步通知走相同的原子幂等更新 + 加值逻辑，用于网关回调丢失等场景的人工补单。
     * @param orderId 订单ID（必须是 type=recharge 且当前状态为待支付）
     * @return 结果
     */
    R markOrderPaidManually(Long orderId);
}
