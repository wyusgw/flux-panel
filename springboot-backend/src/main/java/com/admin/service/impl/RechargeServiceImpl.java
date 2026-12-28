package com.admin.service.impl;

import cn.hutool.crypto.digest.DigestUtil;
import com.admin.common.dto.RechargeDto;
import com.admin.common.lang.R;
import com.admin.common.utils.EpayUtil;
import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.NotificationUtil;
import com.admin.common.utils.PaymentGatewayUtil;
import com.admin.entity.Order;
import com.admin.entity.User;
import com.admin.entity.ViteConfig;
import com.admin.mapper.OrderMapper;
import com.admin.service.InviteCommissionService;
import com.admin.service.RechargeService;
import com.admin.service.UserService;
import com.admin.service.ViteConfigService;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * <p>
 * 钱包充值 / 支付网关对接服务实现类（目前仅支持易支付 EPay）
 * </p>
 */
@Service
public class RechargeServiceImpl extends ServiceImpl<OrderMapper, Order> implements RechargeService {

    static final String CONFIG_PAYMENT_MIN_AMOUNT = "payment_min_amount";
    static final String CONFIG_PAYMENT_CHANNELS = "payment_config_json";
    static final String ORDER_TYPE_RECHARGE = "recharge";
    static final int ORDER_STATUS_PENDING = 0;
    static final int ORDER_STATUS_PAID = 1;
    static final int ORDER_STATUS_CANCELLED = 2;

    static final String TYPE_EPAY = "epay";
    static final int MAX_PAY_TYPE_LENGTH = 20;
    static final String TYPE_EPUSDT = "epusdt";
    static final String TYPE_TOKENPAY = "tokenpay";
    static final String TYPE_CRYPTOMUS = "cryptomus";
    static final String TYPE_ALIPAY_F2F = "alipayf2f";
    static final String TYPE_WECHAT_NATIVE = "wechatnative";
    static final List<String> SUPPORTED_TYPES = java.util.Arrays.asList(TYPE_EPAY, TYPE_EPUSDT, TYPE_TOKENPAY, TYPE_CRYPTOMUS,
            TYPE_ALIPAY_F2F, TYPE_WECHAT_NATIVE);

    /** 易支付通用的付款方式及名称 */
    static final Map<String, String> PAY_TYPE_LABELS = new LinkedHashMap<>();

    static {
        PAY_TYPE_LABELS.put("alipay", "支付宝");
        PAY_TYPE_LABELS.put("wxpay", "微信支付");
        PAY_TYPE_LABELS.put("qqpay", "QQ钱包");
        PAY_TYPE_LABELS.put("usdt", "USDT");
    }

    @Autowired
    @Lazy
    private UserService userService;

    @Autowired
    @Lazy
    private ViteConfigService viteConfigService;

    @Autowired
    @Lazy
    private NotificationUtil notificationUtil;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private InviteCommissionService inviteCommissionService;

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public R createRechargeOrder(RechargeDto dto, String baseUrl) {
        Integer userId = JwtUtil.getUserIdFromToken();
        if (userId == null) {
            return R.err("用户未登录或token无效");
        }

        if (dto.getRequestId() == null || !dto.getRequestId().matches("[0-9a-f]{32}")) {
            return R.err("缺少有效的充值请求编号，请刷新页面后重试");
        }
        if (dto.getAmount() == null || dto.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            return R.err("充值金额必须大于0");
        }
        BigDecimal maxOrderAmount = User.WALLET_LIMIT;
        if (dto.getAmount().compareTo(maxOrderAmount) > 0) {
            return R.err("充值金额不能超过 99999999.99 元");
        }
        BigDecimal amount = dto.getAmount().setScale(2, RoundingMode.HALF_UP);
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            return R.err("充值金额必须大于0");
        }
        String orderNo = "RC" + DigestUtil.sha256Hex(userId + ":" + dto.getRequestId()).substring(0, 30);
        String requestHash = DigestUtil.sha256Hex(JSONObject.toJSONString(java.util.Arrays.asList(
                dto.getChannelId(), amount.toPlainString(), StringUtils.trimToNull(dto.getPayType()))));
        QueryWrapper<Order> existingCheckout = new QueryWrapper<Order>().eq("order_no", orderNo)
                .eq("user_id", userId).eq("type", ORDER_TYPE_RECHARGE);
        Order existing = this.getOne(existingCheckout);
        if (existing != null) {
            return replayCheckout(existing, dto, amount);
        }
        R alias = replayCheckoutAlias(orderNo, requestHash, userId);
        if (alias != null) {
            return alias;
        }

        BigDecimal minAmount = parseAmount(getConfigValue(CONFIG_PAYMENT_MIN_AMOUNT));
        // Share the channel row lock with other checkouts and hold it until this order commits.
        ViteConfig paymentConfig = viteConfigService.getOne(new QueryWrapper<ViteConfig>()
                .eq("name", CONFIG_PAYMENT_CHANNELS).last("LOCK IN SHARE MODE"));
        User user = userService.getOne(new QueryWrapper<User>().eq("id", userId).last("FOR UPDATE"));
        if (user == null || User.disabledByAdmin(user)) {
            return R.err("账号不可充值");
        }
        // READ COMMITTED and the user lock serialize matching checkouts from separate browsers.
        existing = this.getOne(existingCheckout);
        if (existing != null) {
            return replayCheckout(existing, dto, amount);
        }
        alias = replayCheckoutAlias(orderNo, requestHash, userId);
        if (alias != null) {
            return alias;
        }

        Order pending = this.getOne(matchingCheckouts(userId, dto, amount).eq("order_status", ORDER_STATUS_PENDING)
                .orderByDesc("id").last("LIMIT 1"));
        if (pending != null) {
            R checkout = checkoutResult(pending, true);
            if (checkout.getCode() != 0) return checkout;
            jdbc.update("INSERT INTO recharge_checkout_request (request_no, request_hash, order_id) VALUES (?, ?, ?)",
                    orderNo, requestHash, pending.getId());
            return checkout;
        }

        Order latest = this.getOne(matchingCheckouts(userId, dto, amount).orderByDesc("id").last("LIMIT 1"));
        if (latest != null && Integer.valueOf(ORDER_STATUS_CANCELLED).equals(latest.getOrderStatus())) {
            if (!latest.getOrderNo().equals(dto.getReplaceCancelledOrderNo())) {
                R result = R.err(409, "旧订单仅在面板取消，原付款链接仍可能有效");
                result.setData(Map.of("cancelledOrderNo", latest.getOrderNo()));
                return result;
            }
        } else if (StringUtils.isNotBlank(dto.getReplaceCancelledOrderNo())) {
            return R.err(409, "原充值订单状态已变化，请先查看订单再发起充值");
        }

        if (minAmount != null && dto.getAmount().compareTo(minAmount) < 0) {
            return R.err("充值金额不能低于最小充值金额 " + minAmount + " 元");
        }
        if (paymentConfig == null || StringUtils.isBlank(paymentConfig.getValue())) {
            return R.err("站点未配置可用的支付渠道");
        }
        JSONObject channel = findChannel(paymentConfig.getValue(), dto.getChannelId());
        if (channel == null) {
            return R.err("支付渠道不存在");
        }
        if (!channel.getBooleanValue("enabled")) {
            return R.err("该支付渠道未启用");
        }
        String type = channel.getString("type");
        if (!SUPPORTED_TYPES.contains(type)) {
            return R.err("该支付类型暂未支持");
        }
        if (!isChannelUsable(channel)) {
            return R.err("该支付渠道尚未配置完整");
        }

        JSONObject config = channel.getJSONObject("config");
        String url = config.getString("url");
        String pid = config.getString("pid");
        String secret = config.getString("secret");
        String callbackHost = config.getString("callbackHost");

        String payType = null;
        if (TYPE_EPAY.equals(type)) {
            payType = configuredEpayPayType(channel);
            if (exceedsPayTypeLength(payType)) {
                return R.err("付款方式值不能超过 " + MAX_PAY_TYPE_LENGTH + " 个字符");
            }
            if (payType != null && StringUtils.isNotBlank(dto.getPayType()) && !payType.equals(dto.getPayType())) {
                return R.err("该支付渠道不支持此付款方式");
            }
        } else if (TYPE_TOKENPAY.equals(type)) {
            payType = config.getString("currency").trim();
            if (exceedsPayTypeLength(payType)) {
                return R.err("TokenPay 币种不能超过 " + MAX_PAY_TYPE_LENGTH + " 个字符");
            }
        }

        BigDecimal feeRate = parseFeeRate(config.getString("feeRate"));
        if (feeRate == null) {
            return R.err("该支付渠道的费率配置有误");
        }
        BigDecimal payAmount = payAmountOf(amount, feeRate);
        if (payAmount.compareTo(maxOrderAmount) > 0) {
            return R.err("含手续费的实付金额不能超过 99999999.99 元");
        }

        // The user row lock serializes checkout creation with other credits and settlements.
        BigDecimal pendingCredits = jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM orders WHERE user_id = ? AND type = ? AND order_status = ?",
                BigDecimal.class, userId, ORDER_TYPE_RECHARGE, ORDER_STATUS_PENDING);
        if (user.getWalletBalance().add(pendingCredits).add(amount).compareTo(maxOrderAmount) > 0) {
            return R.err("钱包余额与待支付充值合计不能超过 99999999.99 元");
        }

        String host = StringUtils.isNotBlank(callbackHost) ? stripTrailingSlash(callbackHost) : baseUrl;
        String notifyUrl = host + "/api/v1/recharge/notify/" + type;
        String returnUrl = host + "/shop";

        String subject = rechargeSubject(dto.getLanguage());
        String money = payAmount.toPlainString();
        String gatewayNote = null;

        // 先向网关下单，成功后再保存订单，网关报错时不会留下无法支付的订单
        String payUrl;
        boolean qrCode = false;
        try {
            switch (type) {
                case TYPE_ALIPAY_F2F:
                    payUrl = PaymentGatewayUtil.alipayPrecreate(url, pid, secret, orderNo, payAmount, subject, notifyUrl);
                    qrCode = true;
                    break;
                case TYPE_WECHAT_NATIVE:
                    payUrl = PaymentGatewayUtil.wechatNativeCreate(url, config.getString("appId"), pid,
                            config.getString("serialNo"), secret, orderNo, payAmount, subject, notifyUrl);
                    qrCode = true;
                    break;
                case TYPE_EPUSDT:
                    payUrl = PaymentGatewayUtil.epusdtCreate(url, secret, orderNo, payAmount, notifyUrl, returnUrl);
                    break;
                case TYPE_TOKENPAY:
                    payUrl = PaymentGatewayUtil.tokenpayCreate(url, secret, orderNo, String.valueOf(user.getId()),
                            payAmount, payType, notifyUrl, returnUrl);
                    break;
                case TYPE_CRYPTOMUS: {
                    String currency = cryptomusCurrency(config);
                    BigDecimal invoiceAmount = cryptomusAmount(payAmount, currency, config.getString("rate"));
                    if (invoiceAmount == null) {
                        return R.err("该支付渠道的汇率配置有误");
                    }
                    if (!"CNY".equals(currency)) {
                        gatewayNote = invoiceAmount.toPlainString() + " " + currency;
                    }
                    payUrl = PaymentGatewayUtil.cryptomusCreate(url, pid, secret, orderNo, invoiceAmount, currency, notifyUrl, returnUrl);
                    break;
                }
                default: {
                    Map<String, String> params = new LinkedHashMap<>();
                    params.put("pid", pid);
                    if (payType != null) {
                        params.put("type", payType);
                    }
                    params.put("out_trade_no", orderNo);
                    params.put("notify_url", notifyUrl);
                    params.put("return_url", returnUrl);
                    params.put("name", subject);
                    params.put("money", money);
                    params.put("sign_type", "MD5");
                    params.put("sign", EpayUtil.sign(params, secret));
                    payUrl = stripTrailingSlash(url) + "/submit.php?" + buildQueryString(params);
                }
            }
        } catch (PaymentGatewayUtil.GatewayException e) {
            return R.err(502, e.getMessage());
        }

        Order order = new Order();
        order.setOrderNo(orderNo);
        order.setUserId(user.getId());
        order.setUserName(user.getUser());
        order.setType(ORDER_TYPE_RECHARGE);
        order.setChannelId(dto.getChannelId());
        order.setDisplayName(channel.getString("name"));
        JSONObject snapshot = JSONObject.parseObject(paymentVerification(channel));
        JSONObject checkout = new JSONObject();
        checkout.put("payUrl", payUrl);
        checkout.put("qrCode", qrCode);
        checkout.put("requestPayType", StringUtils.trimToNull(dto.getPayType()));
        snapshot.put("checkout", checkout);
        order.setPaymentVerification(snapshot.toJSONString());
        order.setAmount(amount);
        order.setPayAmount(payAmount);
        order.setPayType(payType);
        order.setOrderStatus(ORDER_STATUS_PENDING);
        String info = "钱包充值（" + channel.getString("name");
        if (TYPE_EPAY.equals(type) && payType != null) {
            info += " · " + PAY_TYPE_LABELS.getOrDefault(payType, payType);
        } else if (TYPE_TOKENPAY.equals(type)) {
            info += " · " + payType;
        }
        if (payAmount.compareTo(amount) != 0) {
            info += "，实付 " + money + " 元";
        }
        if (gatewayNote != null) {
            info += "，账单 " + gatewayNote;
        }
        order.setInfo(info.codePointCount(0, info.length()) >= 500
                ? info.substring(0, info.offsetByCodePoints(0, 498)) + "…）"
                : info + "）");
        long currentTime = System.currentTimeMillis();
        order.setCreatedTime(currentTime);
        order.setUpdatedTime(currentTime);
        order.setStatus(1);

        boolean saved = this.save(order);
        if (!saved) {
            return R.err(503, "创建充值订单失败");
        }

        return checkoutResult(order, true);
    }

    static String rechargeSubject(String language) {
        return switch (Objects.toString(language, "zh-CN")) {
            case "en" -> "Wallet top-up";
            case "zh-TW" -> "錢包充值";
            default -> "钱包充值";
        };
    }

    private R replayCheckout(Order order, RechargeDto request, BigDecimal amount) {
        JSONObject snapshot = readPaymentVerification(order.getPaymentVerification());
        JSONObject checkout = snapshot == null ? null : snapshot.getJSONObject("checkout");
        String previousPayType = checkout == null ? null : checkout.getString("requestPayType");
        if (!Objects.equals(order.getChannelId(), request.getChannelId()) || order.getAmount().compareTo(amount) != 0
                || !Objects.equals(previousPayType, StringUtils.trimToNull(request.getPayType()))) {
            return R.err(409, "充值请求编号已用于其他订单");
        }
        return checkoutResult(order, true);
    }

    private static QueryWrapper<Order> matchingCheckouts(Integer userId, RechargeDto request, BigDecimal amount) {
        String payType = StringUtils.trimToNull(request.getPayType());
        return new QueryWrapper<Order>().eq("user_id", userId).eq("type", ORDER_TYPE_RECHARGE)
                .eq("channel_id", request.getChannelId()).eq("amount", amount).eq(payType != null, "pay_type", payType);
    }

    private R replayCheckoutAlias(String requestNo, String requestHash, Integer userId) {
        CheckoutAlias alias = jdbc.query("SELECT request_hash, order_id FROM recharge_checkout_request WHERE request_no = ?",
                rows -> rows.next() ? new CheckoutAlias(rows.getString("request_hash"), rows.getLong("order_id")) : null, requestNo);
        if (alias == null) {
            return null;
        }
        if (!requestHash.equals(alias.requestHash())) {
            return R.err(409, "充值请求编号已用于其他订单");
        }
        Order order = this.getById(alias.orderId());
        if (order == null || !Objects.equals(order.getUserId(), userId.longValue()) || !ORDER_TYPE_RECHARGE.equals(order.getType())) {
            return R.err("原充值订单不可查询");
        }
        return checkoutResult(order, true);
    }

    private record CheckoutAlias(String requestHash, Long orderId) {}

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String handleEpayNotify(Map<String, String> params) {
        String outTradeNo = params.get("out_trade_no");
        if (StringUtils.isBlank(outTradeNo)) {
            return "fail";
        }

        Order order = this.getOne(new QueryWrapper<Order>().eq("order_no", outTradeNo));
        if (order == null || !ORDER_TYPE_RECHARGE.equals(order.getType())) {
            return "fail";
        }

        JSONObject channel = channelForCallback(order);
        if (channel == null || !TYPE_EPAY.equals(channel.getString("type"))) {
            return "fail";
        }
        JSONObject config = channel.getJSONObject("config");
        String secret = config == null ? null : config.getString("secret");
        if (StringUtils.isBlank(secret) || !EpayUtil.verify(params, secret)) {
            return "fail";
        }

        if (!"TRADE_SUCCESS".equals(params.get("trade_status"))) {
            return "fail";
        }

        // 回调的商户号与金额必须和下单时一致，避免同一密钥下其他订单或改价的通知被当成本订单入账
        String pid = config.getString("pid");
        if (StringUtils.isNotBlank(params.get("pid")) && !params.get("pid").equals(pid)) {
            return "fail";
        }
        BigDecimal paidMoney = parseAmount(params.get("money"));
        // 新订单核对含手续费的实付金额，升级前创建的订单没有 pay_amount，按到账金额核对
        BigDecimal expectedMoney = order.getPayAmount() != null ? order.getPayAmount() : order.getAmount();
        if (paidMoney == null || expectedMoney == null || paidMoney.compareTo(expectedMoney) != 0) {
            return "fail";
        }

        markPaid(order, channel, params.get("trade_no"));
        return "success";
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean handleEpusdtNotify(String rawBody) {
        com.alibaba.fastjson2.JSONObject body = parseBody(rawBody);
        if (body == null) return false;
        PendingNotify pending = loadOrder(body.getString("order_id"), TYPE_EPUSDT);
        if (pending == null) return false;
        if (!PaymentGatewayUtil.epusdtVerify(body, pending.config.getString("secret"))) return false;
        // 状态 1 等待支付，2 支付成功，3 已过期
        if (body.getIntValue("status") != 2) return false;
        if (!amountMatches(body.getBigDecimal("amount"), pending.order)) return false;
        markPaid(pending.order, pending.channel, body.getString("trade_id"));
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean handleTokenpayNotify(String rawBody) {
        com.alibaba.fastjson2.JSONObject body = parseBody(rawBody);
        if (body == null) return false;
        PendingNotify pending = loadOrder(body.getString("OutOrderId"), TYPE_TOKENPAY);
        if (pending == null) return false;
        if (!PaymentGatewayUtil.tokenpayVerify(body, pending.config.getString("secret"))) return false;
        // 状态 0 待支付，1 已支付，2 已过期
        if (body.getIntValue("Status") != 1) return false;
        if (!amountMatches(body.getBigDecimal("ActualAmount"), pending.order)) return false;
        markPaid(pending.order, pending.channel, body.getString("Id"), body.getString("BlockTransactionId"));
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean handleCryptomusNotify(String rawBody) {
        com.alibaba.fastjson2.JSONObject body = parseBody(rawBody);
        if (body == null) return false;
        PendingNotify pending = loadOrder(body.getString("order_id"), TYPE_CRYPTOMUS);
        if (pending == null) return false;
        if (!PaymentGatewayUtil.cryptomusVerify(rawBody, pending.config.getString("secret"))) return false;
        // paid 足额支付，paid_over 超额支付；其余状态（处理中、少付、取消等）不入账
        String status = body.getString("status");
        if (!"paid".equals(status) && !"paid_over".equals(status)) return false;
        // 账单金额在下单时由本系统确定并经网关签名回传，验签通过即可信，这里不再按人民币金额比对
        markPaid(pending.order, pending.channel, body.getString("uuid"));
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean handleAlipayF2fNotify(Map<String, String> params) {
        PendingNotify pending = loadOrder(params.get("out_trade_no"), TYPE_ALIPAY_F2F);
        if (pending == null) return false;
        if (!PaymentGatewayUtil.alipayVerify(params, pending.config.getString("publicKey"))) return false;
        String appId = params.get("app_id");
        if (StringUtils.isNotBlank(appId) && !appId.equals(pending.config.getString("pid"))) return false;
        String status = params.get("trade_status");
        if (!"TRADE_SUCCESS".equals(status) && !"TRADE_FINISHED".equals(status)) return false;
        if (!amountMatches(parseAmount(params.get("total_amount")), pending.order)) return false;
        markPaid(pending.order, pending.channel, params.get("trade_no"));
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean handleWechatNativeNotify(String timestamp, String nonce, String signature, String rawBody) {
        com.alibaba.fastjson2.JSONObject body = parseBody(rawBody);
        if (body == null || !"TRANSACTION.SUCCESS".equals(body.getString("event_type"))) return false;
        // 订单号在加密的 resource 里，先找出用这些密钥能解密并验签的微信支付渠道
        List<JSONObject> active = channelsOfType(TYPE_WECHAT_NATIVE);
        if (finishWechatNotify(timestamp, nonce, signature, rawBody, body, active)) {
            return true;
        }
        List<JSONObject> archived = this.list(new QueryWrapper<Order>().select("DISTINCT payment_verification")
                        .like("payment_verification", "\"type\":\"" + TYPE_WECHAT_NATIVE + "\""))
                .stream().map(order -> readPaymentVerification(order.getPaymentVerification())).toList();
        return finishWechatNotify(timestamp, nonce, signature, rawBody, body, archived);
    }

    private boolean finishWechatNotify(String timestamp, String nonce, String signature, String rawBody,
                                       com.alibaba.fastjson2.JSONObject body, List<JSONObject> channels) {
        for (JSONObject channel : channels) {
            if (channel == null) continue;
            JSONObject config = channel.getJSONObject("config");
            if (config == null) continue;
            if (!PaymentGatewayUtil.wechatVerifyNotify(timestamp, nonce, rawBody, signature, config.getString("publicKey"),
                    System.currentTimeMillis() / 1000)) {
                continue;
            }
            com.alibaba.fastjson2.JSONObject transaction = PaymentGatewayUtil.wechatDecryptResource(
                    body.getJSONObject("resource"), config.getString("apiV3Key"));
            if (transaction == null) continue;

            PendingNotify pending = loadOrder(transaction.getString("out_trade_no"), TYPE_WECHAT_NATIVE);
            if (pending == null) continue;
            // Do not use a different order's archived credentials to authorize the payment.
            if (!StringUtils.equals(config.getString("publicKey"), pending.config.getString("publicKey"))
                    || !StringUtils.equals(config.getString("apiV3Key"), pending.config.getString("apiV3Key"))) continue;
            if (!StringUtils.equals(transaction.getString("mchid"), pending.config.getString("pid"))
                    || !StringUtils.equals(transaction.getString("appid"), pending.config.getString("appId"))) {
                return false;
            }
            if (!"SUCCESS".equals(transaction.getString("trade_state"))) return false;
            com.alibaba.fastjson2.JSONObject amount = transaction.getJSONObject("amount");
            BigDecimal paid = amount == null || amount.get("total") == null ? null
                    : new BigDecimal(amount.getLongValue("total")).movePointLeft(2);
            if (!amountMatches(paid, pending.order)) return false;
            markPaid(pending.order, pending.channel, transaction.getString("transaction_id"));
            return true;
        }
        return false;
    }

    @Override
    public R getRechargeOrderStatus(String orderNo) {
        return readRechargeOrder(orderNo, false);
    }

    @Override
    public R resumeRechargeOrder(String orderNo) {
        return readRechargeOrder(orderNo, true);
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public R cancelUnrecoverable(String orderNo) {
        Integer userId = JwtUtil.getUserIdFromToken();
        if (userId == null || StringUtils.isBlank(orderNo)) return R.err("缺少用户或订单号");
        userService.getOne(new QueryWrapper<User>().eq("id", userId).last("FOR UPDATE"));
        Order order = getOne(new QueryWrapper<Order>().eq("order_no", orderNo).eq("user_id", userId)
                .eq("type", ORDER_TYPE_RECHARGE).last("FOR UPDATE"));
        if (order == null) return R.err("订单不存在");
        if (!Integer.valueOf(ORDER_STATUS_PENDING).equals(order.getOrderStatus())) return checkoutResult(order, false);
        if (checkoutResult(order, true).getCode() != 409) return R.err("该订单仍可继续付款");
        if (!update(new UpdateWrapper<Order>().eq("id", order.getId()).eq("order_status", ORDER_STATUS_PENDING)
                .set("order_status", ORDER_STATUS_CANCELLED).set("updated_time", System.currentTimeMillis()))) {
            return R.err("订单状态已变化，请刷新");
        }
        order.setOrderStatus(ORDER_STATUS_CANCELLED);
        return checkoutResult(order, false);
    }

    private R readRechargeOrder(String orderNo, boolean includeCheckout) {
        Integer userId = JwtUtil.getUserIdFromToken();
        if (userId == null) {
            return R.err("用户未登录或token无效");
        }
        if (StringUtils.isBlank(orderNo)) {
            return R.err("订单号不能为空");
        }
        Order order = this.getOne(new QueryWrapper<Order>()
                .eq("order_no", orderNo).eq("user_id", userId).eq("type", ORDER_TYPE_RECHARGE));
        if (order == null) {
            return R.err("订单不存在");
        }
        return checkoutResult(order, includeCheckout);
    }

    private R checkoutResult(Order order, boolean includeCheckout) {
        JSONObject result = new JSONObject();
        result.put("orderNo", order.getOrderNo());
        result.put("orderStatus", order.getOrderStatus());
        if (Integer.valueOf(ORDER_STATUS_CANCELLED).equals(order.getOrderStatus())) {
            result.put("paymentMayStillSettle", true);
        }
        if (includeCheckout && Integer.valueOf(ORDER_STATUS_PENDING).equals(order.getOrderStatus())) {
            JSONObject snapshot = readPaymentVerification(order.getPaymentVerification());
            JSONObject checkout = snapshot == null ? null : snapshot.getJSONObject("checkout");
            String url = checkout == null ? null : checkout.getString("payUrl");
            boolean qrCode = checkout != null && checkout.getBooleanValue("qrCode");
            if (StringUtils.isBlank(url) || (!qrCode && !url.matches("(?i)^https?://.+"))) {
                R error = R.err(409, "该订单没有可恢复的支付信息");
                error.setData(Map.of("unrecoverableOrderNo", order.getOrderNo()));
                return error;
            }
            result.put("payUrl", url);
            result.put("qrCode", qrCode);
            result.put("payAmount", order.getPayAmount() != null ? order.getPayAmount() : order.getAmount());
        }
        return R.ok(result);
    }

    /** 回调对应的待处理订单及其渠道配置 */
    private static class PendingNotify {
        Order order;
        JSONObject config;
        JSONObject channel;
    }

    /** 查订单并校验渠道类型；订单不存在、渠道已删除或类型不符时返回 null */
    private PendingNotify loadOrder(String orderNo, String expectedType) {
        if (StringUtils.isBlank(orderNo)) return null;
        Order order = this.getOne(new QueryWrapper<Order>().eq("order_no", orderNo));
        if (order == null || !ORDER_TYPE_RECHARGE.equals(order.getType())) return null;
        PendingNotify pending = new PendingNotify();
        pending.order = order;
        JSONObject channel = channelForCallback(order);
        if (channel == null || !expectedType.equals(channel.getString("type"))) return null;
        JSONObject config = channel.getJSONObject("config");
        if (config == null) return null;
        pending.config = config;
        pending.channel = channel;
        return pending;
    }

    private static com.alibaba.fastjson2.JSONObject parseBody(String rawBody) {
        if (StringUtils.isBlank(rawBody)) return null;
        try {
            return com.alibaba.fastjson2.JSON.parseObject(rawBody);
        } catch (Exception e) {
            return null;
        }
    }

    /** 回调金额必须等于含手续费的实付金额（升级前的旧订单按到账金额） */
    private static boolean amountMatches(BigDecimal paid, Order order) {
        BigDecimal expected = order.getPayAmount() != null ? order.getPayAmount() : order.getAmount();
        return paid != null && expected != null && paid.compareTo(expected) == 0;
    }

    /**
     * 已验签并核对的到账通知可以结算本地已取消的订单；重复通知只确认已支付状态。
     * 加值失败时抛出异常，让订单状态一起回滚，网关重试时还能重新处理，不会出现已支付却没加值
     */
    private void markPaid(Order order, JSONObject channel, String tradeNo) {
        markPaid(order, channel, tradeNo, null);
    }

    private void markPaid(Order order, JSONObject channel, String providerTradeNo, String legacyTradeNo) {
        String tradeNo = StringUtils.trimToNull(providerTradeNo);
        if (tradeNo == null || tradeNo.codePointCount(0, tradeNo.length()) > 64) {
            throw new IllegalStateException("支付回调缺少有效的网关交易号");
        }
        User user = lockOrderUser(order);
        if (user == null) {
            throw new IllegalStateException("充值订单的用户不存在");
        }
        Order latest = this.getOne(new QueryWrapper<Order>().eq("id", order.getId()).last("FOR UPDATE"));
        if (latest == null) {
            throw new IllegalStateException("充值订单不存在");
        }
        String knownTrade = StringUtils.trimToNull(latest.getTradeNo());
        if (knownTrade != null && !knownTrade.equals(tradeNo) && !knownTrade.equals(legacyTradeNo)) {
            throw new IllegalStateException("充值订单已关联其他网关交易: " + order.getOrderNo());
        }

        claimGatewayTrade(latest, gatewayAccount(channel), tradeNo, StringUtils.trimToNull(legacyTradeNo));
        String verification = StringUtils.isBlank(latest.getPaymentVerification()) ? paymentVerification(channel) : null;
        if (Integer.valueOf(ORDER_STATUS_PAID).equals(latest.getOrderStatus())) {
            // A callback arriving after manual credit registers the trade without adding funds again.
            if ((knownTrade == null || verification != null) && !this.update(new UpdateWrapper<Order>().eq("id", latest.getId())
                    .set(knownTrade == null, "trade_no", tradeNo)
                    .set(verification != null, "payment_verification", verification))) {
                throw new IllegalStateException("无法补记充值交易号");
            }
            return;
        }

        long now = System.currentTimeMillis();
        boolean updated = this.update(new UpdateWrapper<Order>()
                .eq("id", order.getId())
                .in("order_status", ORDER_STATUS_PENDING, ORDER_STATUS_CANCELLED)
                .set("order_status", ORDER_STATUS_PAID)
                .set("trade_no", tradeNo)
                .set(verification != null, "payment_verification", verification)
                .set("paid_time", now)
                .set("updated_time", now));
        if (!updated) {
            throw new IllegalStateException("无法确认充值订单已入账");
        }
        if (!creditWallet(user, order, now)) {
            throw new IllegalStateException("充值加值失败，订单 " + order.getOrderNo());
        }
    }

    private void claimGatewayTrade(Order order, GatewayAccount account, String tradeNo, String legacyTradeNo) {
        String scope = DigestUtil.sha256Hex(JSONObject.toJSONString(java.util.Arrays.asList(
                account.type(), account.merchant(), account.endpoint())));
        jdbc.update("INSERT INTO recharge_gateway_trade (gateway_scope, trade_no, order_id) VALUES (?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE order_id = order_id", scope, tradeNo, order.getId());
        Long owner = jdbc.queryForObject("SELECT order_id FROM recharge_gateway_trade WHERE gateway_scope = ? AND trade_no = ? FOR UPDATE",
                Long.class, scope, tradeNo);
        if (!Objects.equals(owner, order.getId())) {
            throw duplicateTrade(order);
        }

        List<String> identifiers = legacyTradeNo == null || legacyTradeNo.equals(tradeNo)
                ? List.of(tradeNo) : List.of(tradeNo, legacyTradeNo);
        // Older paid rows predate the unique claims table. Use a current read and their archived credentials.
        List<Order> paid = this.list(new QueryWrapper<Order>().eq("type", ORDER_TYPE_RECHARGE)
                .eq("order_status", ORDER_STATUS_PAID).in("trade_no", identifiers).ne("id", order.getId())
                .last("FOR UPDATE"));
        for (Order previous : paid) {
            JSONObject historicalChannel = readPaymentVerification(previous.getPaymentVerification());
            if (historicalChannel == null || account.mayMatch(gatewayAccount(historicalChannel))) {
                throw duplicateTrade(order);
            }
        }
    }

    private static IllegalStateException duplicateTrade(Order order) {
        return new IllegalStateException("网关交易已关联其他充值订单，需核对订单: " + order.getOrderNo());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public R markOrderPaidManually(Long orderId) {
        Order order = this.getById(orderId);
        if (order == null) {
            return R.err("订单不存在");
        }
        if (!ORDER_TYPE_RECHARGE.equals(order.getType())) {
            return R.err("仅充值类型订单支持此操作");
        }
        if (order.getOrderStatus() != null && order.getOrderStatus() == ORDER_STATUS_PAID) {
            return R.ok("订单已是已支付状态");
        }

        User user = lockOrderUser(order);
        if (user == null) {
            return R.err("用户不存在，加值失败");
        }
        long now = System.currentTimeMillis();
        // 与网关回调走相同的原子条件更新，避免与真实回调并发时重复加值
        boolean updated = this.update(new UpdateWrapper<Order>()
                .eq("id", orderId)
                .eq("order_status", ORDER_STATUS_PENDING)
                .set("order_status", ORDER_STATUS_PAID)
                .set("paid_time", now)
                .set("updated_time", now));

        if (!updated) {
            return R.err("订单状态已变化，请刷新后重试");
        }

        if (!creditWallet(user, order, now)) {
            throw new IllegalStateException("加值失败");
        }

        return R.ok("已标记为支付成功并完成加值");
    }

    private User lockOrderUser(Order order) {
        return userService.getOne(new QueryWrapper<User>().eq("id", order.getUserId()).last("FOR UPDATE"));
    }

    /**
     * 充值订单转为已支付后的加值动作：更新用户钱包余额并推送通知。
     * 由网关异步通知与管理员手动标记两处共用，调用前必须已完成订单状态的原子转换。
     */
    private boolean creditWallet(User user, Order order, long now) {
        // 原子加值：写回读到的余额会覆盖同时发生的购买或其他充值
        boolean credited = userService.update(null, new UpdateWrapper<User>()
                .eq("id", user.getId())
                .setSql("wallet_balance = wallet_balance + " + order.getAmount().toPlainString())
                .set("updated_time", now));
        if (!credited) {
            return false;
        }
        BigDecimal newBalance = userService.getById(user.getId()).getWalletBalance();

        if (user.getInviterId() != null) {
            inviteCommissionService.accrue(user, order, getConfigValue("invite_commission_percent"),
                    "true".equals(getConfigValue("invite_recurring_commission")), now);
        }
        notificationUtil.notifyPaymentSuccess(user, order.getAmount(), newBalance);
        return true;
    }

    // ========== 私有辅助方法 ==========

    private String getConfigValue(String name) {
        ViteConfig config = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", name));
        return config != null ? config.getValue() : null;
    }

    private BigDecimal parseAmount(String value) {
        if (StringUtils.isBlank(value)) {
            return null;
        }
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private boolean isChannelUsable(JSONObject channel) {
        if (channel == null || !channel.getBooleanValue("enabled")) {
            return false;
        }
        return isConfigComplete(channel.getString("type"), channel.getJSONObject("config"));
    }

    /** 各类型必填项：EPay 需 URL、PID、密钥；EPUSDT 需 URL、Token；TokenPay 需 URL、ApiToken、币种；Cryptomus 需商户 UUID、API Key */
    static boolean isConfigComplete(String type, JSONObject config) {
        if (config == null || !SUPPORTED_TYPES.contains(type) || StringUtils.isBlank(config.getString("secret"))) {
            return false;
        }
        switch (type) {
            case TYPE_EPAY:
                return StringUtils.isNotBlank(config.getString("url")) && StringUtils.isNotBlank(config.getString("pid"));
            case TYPE_EPUSDT:
                return StringUtils.isNotBlank(config.getString("url"));
            case TYPE_TOKENPAY:
                return StringUtils.isNotBlank(config.getString("url")) && StringUtils.isNotBlank(config.getString("currency"));
            case TYPE_CRYPTOMUS:
                return StringUtils.isNotBlank(config.getString("pid"));
            case TYPE_ALIPAY_F2F:
                return StringUtils.isNotBlank(config.getString("pid")) && StringUtils.isNotBlank(config.getString("publicKey"));
            case TYPE_WECHAT_NATIVE:
                return StringUtils.isNotBlank(config.getString("pid")) && StringUtils.isNotBlank(config.getString("appId"))
                        && StringUtils.isNotBlank(config.getString("serialNo")) && StringUtils.isNotBlank(config.getString("apiV3Key"))
                        && StringUtils.isNotBlank(config.getString("publicKey"));
            default:
                return false;
        }
    }

    /** Cryptomus 账单币种，留空为 CNY */
    static String cryptomusCurrency(JSONObject config) {
        String currency = config.getString("currency");
        return StringUtils.isBlank(currency) ? "CNY" : currency.trim().toUpperCase();
    }

    /**
     * Cryptomus 账单金额：币种为 CNY 时直接用人民币实付金额；
     * 其他币种需配置汇率（1 单位该币种 = 多少元），按 实付 ÷ 汇率 向上取整到分，返回 null 表示汇率无效
     */
    static BigDecimal cryptomusAmount(BigDecimal payAmount, String currency, String rate) {
        if ("CNY".equals(currency)) {
            return payAmount.setScale(2, RoundingMode.HALF_UP);
        }
        if (StringUtils.isBlank(rate)) return null;
        try {
            BigDecimal value = new BigDecimal(rate.trim());
            if (value.compareTo(BigDecimal.ZERO) <= 0) return null;
            return payAmount.divide(value, 2, RoundingMode.UP);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private List<JSONObject> channelsOfType(String type) {
        List<JSONObject> result = new ArrayList<>();
        String json = getConfigValue(CONFIG_PAYMENT_CHANNELS);
        if (StringUtils.isBlank(json)) {
            return result;
        }
        try {
            JSONArray channels = JSONArray.parseArray(json);
            for (int i = 0; i < channels.size(); i++) {
                JSONObject channel = channels.getJSONObject(i);
                if (type.equals(channel.getString("type"))) {
                    result.add(channel);
                }
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    private JSONObject channelForCallback(Order order) {
        return StringUtils.isBlank(order.getPaymentVerification())
                ? findChannel(getConfigValue(CONFIG_PAYMENT_CHANNELS), order.getChannelId())
                : readPaymentVerification(order.getPaymentVerification());
    }

    private record GatewayAccount(String type, String merchant, String endpoint) {
        boolean mayMatch(GatewayAccount other) {
            return (type == null || other.type == null || type.equals(other.type))
                    && (merchant == null || other.merchant == null || merchant.equals(other.merchant))
                    && (endpoint == null || other.endpoint == null || endpoint.equals(other.endpoint));
        }
    }

    private static GatewayAccount gatewayAccount(JSONObject channel) {
        String type = channel.getString("type");
        JSONObject config = channel.getJSONObject("config");
        String merchant = config == null ? null : StringUtils.trimToNull(config.getString("pid"));
        String endpoint = channel.getString("gatewayEndpoint");
        if (endpoint == null && (TYPE_EPAY.equals(type) || TYPE_EPUSDT.equals(type) || TYPE_TOKENPAY.equals(type))) {
            endpoint = config == null ? null : gatewayEndpoint(config.getString("url"));
            // EPay's previous snapshots already contain a checkout URL on the configured instance.
            JSONObject checkout = channel.getJSONObject("checkout");
            if (endpoint == null && TYPE_EPAY.equals(type) && checkout != null) {
                endpoint = StringUtils.removeEnd(gatewayEndpoint(checkout.getString("payUrl")), "/submit.php");
            }
        }
        return new GatewayAccount(type, merchant, endpoint);
    }

    private static String gatewayEndpoint(String url) {
        if (StringUtils.isBlank(url)) {
            return null;
        }
        try {
            URI uri = URI.create(url.trim()).normalize();
            if (uri.getHost() == null) {
                return null;
            }
            int port = uri.getPort();
            boolean defaultPort = port == 80 && "http".equalsIgnoreCase(uri.getScheme())
                    || port == 443 && "https".equalsIgnoreCase(uri.getScheme());
            return uri.getHost().toLowerCase(Locale.ROOT) + (port < 0 || defaultPort ? "" : ":" + port)
                    + stripTrailingSlash(StringUtils.defaultString(uri.getRawPath()));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static String paymentVerification(JSONObject channel) {
        JSONObject verification = new JSONObject();
        String type = channel.getString("type");
        verification.put("type", type);
        String endpoint = gatewayAccount(channel).endpoint();
        if (endpoint != null) {
            verification.put("gatewayEndpoint", endpoint);
        }
        JSONObject original = channel.getJSONObject("config");
        JSONObject credentials = new JSONObject();
        if (original != null) {
            List<String> fields = switch (type) {
                case TYPE_WECHAT_NATIVE -> List.of("pid", "appId", "publicKey", "apiV3Key");
                case TYPE_ALIPAY_F2F -> List.of("pid", "publicKey");
                default -> List.of("pid", "secret");
            };
            fields.forEach(field -> credentials.put(field, original.getString(field)));
        }
        verification.put("config", credentials);
        return verification.toJSONString();
    }

    private static JSONObject readPaymentVerification(String json) {
        try {
            return JSONObject.parseObject(json);
        } catch (RuntimeException e) {
            return null;
        }
    }

    static JSONObject findChannel(String json, String channelId) {
        if (StringUtils.isBlank(channelId)) {
            return null;
        }
        if (StringUtils.isBlank(json)) {
            return null;
        }
        try {
            JSONArray channels = JSONArray.parseArray(json);
            for (int i = 0; i < channels.size(); i++) {
                JSONObject channel = channels.getJSONObject(i);
                if (channelId.equals(channel.getString("id"))) {
                    return channel;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 单选渠道可以使用自定义值，旧多选渠道沿用第一个预设付款方式。 */
    static String configuredEpayPayType(JSONObject channel) {
        Object raw = channel == null ? null : channel.get("payTypes");
        if (!(raw instanceof JSONArray types)) {
            return null;
        }
        if (types.size() == 1 && types.get(0) instanceof String type) {
            return StringUtils.trimToNull(type);
        }
        for (Object value : types) {
            if (value instanceof String type && PAY_TYPE_LABELS.containsKey(type)) {
                return type;
            }
        }
        return null;
    }

    static boolean exceedsPayTypeLength(String value) {
        if (value == null) {
            return false;
        }
        String normalized = value.trim();
        return normalized.codePointCount(0, normalized.length()) > MAX_PAY_TYPE_LENGTH;
    }

    /** 费率（百分比），留空为 0；不是 0～100 之间的数字返回 null */
    static BigDecimal parseFeeRate(String value) {
        if (StringUtils.isBlank(value)) {
            return BigDecimal.ZERO;
        }
        try {
            BigDecimal rate = new BigDecimal(value.trim());
            if (rate.compareTo(BigDecimal.ZERO) < 0 || rate.compareTo(new BigDecimal("100")) > 0) {
                return null;
            }
            return rate;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 实付金额 = 到账金额 ×（1 + 费率%），保留两位小数，四舍五入 */
    static BigDecimal payAmountOf(BigDecimal amount, BigDecimal feeRate) {
        BigDecimal fee = amount.multiply(feeRate).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
        return amount.add(fee).setScale(2, RoundingMode.HALF_UP);
    }


    private static String stripTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private String buildQueryString(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(entry.getKey()).append('=').append(urlEncode(entry.getValue()));
        }
        return sb.toString();
    }

    private String urlEncode(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (UnsupportedEncodingException e) {
            return value;
        }
    }
}
