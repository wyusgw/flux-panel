package com.admin.service.impl;

import com.admin.common.utils.WebSocketServer;

import com.admin.common.dto.ManualEntryDto;
import com.admin.common.lang.R;
import com.admin.common.utils.JwtUtil;
import com.admin.entity.Order;
import com.admin.entity.PackagePlan;
import com.admin.entity.RedeemCode;
import com.admin.entity.User;
import com.admin.mapper.OrderMapper;
import com.admin.service.ForwardService;
import com.admin.service.OrderService;
import com.admin.service.PackagePlanService;
import com.admin.service.RechargeService;
import com.admin.service.RedeemCodeService;
import com.admin.service.TaskQueueService;
import com.admin.service.UserService;
import com.admin.service.impl.task.OrderPurchaseTaskHandler;
import com.admin.entity.TaskQueue;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

@Service
public class OrderServiceImpl extends ServiceImpl<OrderMapper, Order> implements OrderService {

    private static final String ERROR_USER_NOT_FOUND = "用户不存在";
    private static final String ERROR_ACCOUNT_DISABLED = "账号已被禁用，无法购买套餐";
    private static final String ERROR_PACKAGE_NOT_FOUND = "套餐不存在或已下架";
    private static final String ERROR_INSUFFICIENT_BALANCE = "钱包余额不足，请先充值";
    private static final String ORDER_TYPE_PACKAGE = "package";
    private static final String WALLET_MANUAL = "wallet_manual";
    private static final String INVITE_MANUAL = "invite_manual";
    private static final List<String> INVITE_TYPES = List.of("invite_commission", INVITE_MANUAL);
    private static final String ORDER_TYPE_RECHARGE = "recharge";
    private static final String ORDER_TYPE_REDEEM_BALANCE = "redeem_balance";
    private static final Pattern REQUEST_ID_FORMAT = Pattern.compile("[0-9a-f]{32}");
    private static final String REQUEST_CONFLICT = "请求编号已用于其他订单";
    private static final String RENEWAL_STATE_CHANGED = "套餐周期或流量重置时间已变化，请刷新后确认是否续费";
    private static final String RECEIPT_CHANGED = "该项目的订单记录已变化，请检查订单后再提交";
    private static final int ORDER_STATUS_PENDING = 0;
    private static final int ORDER_STATUS_PAID = 1;
    private static final int ORDER_STATUS_CANCELLED = 2;
    // 套餐流量/规则数填 0 表示不限；User.flow/User.num 现有的"无限"约定用的是 99999 这个哨兵值
    // （参见 ExpiryReminderAsync/前端 dashboard.tsx 的 formatFlow/formatNumber），这里购买时直接
    // 把 0 换算成 99999，就能直接复用现有那一整套"无限"展示与到期提醒跳过逻辑，不用另外改枚举点
    private static final long UNLIMITED_FLOW = 99999L;

    @Autowired
    @Lazy
    private UserService userService;

    @Autowired
    @Lazy
    private PackagePlanService packagePlanService;

    @Autowired
    @Lazy
    private RedeemCodeService redeemCodeService;

    @Autowired
    @Lazy
    private RechargeService rechargeService;

    @Autowired
    @Lazy
    private ForwardService forwardService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    /** 提交订单后最多等多久拿结果，超过则返回「处理中」，由前端稍后刷新 */
    private static final long PURCHASE_WAIT_MS = 8000L;
    private static final long PURCHASE_POLL_MS = 150L;

    @Autowired
    @Lazy
    private TaskQueueService taskQueueService;

    /**
     * 手动购买套餐：先做预校验（套餐、兑换码、余额），这些业务性拒绝当场返回；通过后登记到任务队列，
     * 由队列处理器真正扣款和应用套餐，这里短暂等待结果，对调用方来说仍是"提交即得到结果"。
     * 超过等待时间还没处理完则返回 data.pending=true，前端提示处理中并稍后刷新。
     */
    @Override
    public R purchasePackage(Long packageId, String redeemCode, String requestId, String renewalState, String previousOrderNo) {
        if (packageId == null) {
            return R.err(ERROR_PACKAGE_NOT_FOUND);
        }
        return submitWalletOrder(packageId, StringUtils.trimToNull(redeemCode), requestId, renewalState, previousOrderNo);
    }

    private R submitWalletOrder(Long packageId, String redeemCode, String requestId, String renewalState, String previousOrderNo) {
        long submittedAt = System.currentTimeMillis();
        Integer userId = JwtUtil.getUserIdFromToken();
        if (userId == null) {
            return R.err("用户未登录或token无效");
        }

        if (requestId == null || !REQUEST_ID_FORMAT.matcher(requestId).matches()) {
            return R.err("缺少有效的订单请求编号，请刷新页面后重试");
        }

        R admission = transactionTemplate.execute(status -> admitWalletOrder(userId, packageId, redeemCode,
                requestId, renewalState, StringUtils.defaultString(previousOrderNo), submittedAt));
        if (!(admission.getData() instanceof Long queueId)) {
            return admission;
        }
        taskQueueService.dispatch(queueId);
        return awaitPurchase(queueId);
    }

    private R admitWalletOrder(Integer userId, Long packageId, String redeemCode, String requestId,
                               String renewalState, String previousOrderNo, long submittedAt) {
        // 预校验和登记在用户行锁之内；等待队列结果之前先提交事务。
        User user = lockUser(userId.longValue());
        if (user == null) {
            return R.err(ERROR_USER_NOT_FOUND);
        }

        String orderNo = walletOrderNo(user.getId(), requestId);
        Order existingOrder = this.getOne(new QueryWrapper<Order>().eq("order_no", orderNo).eq("user_id", userId));
        if (existingOrder != null) {
            if (!matchesRequest(packageId, redeemCode, existingOrder.getPackageId(), existingOrder.getRedeemCode())) {
                return R.err(REQUEST_CONFLICT);
            }
            return ORDER_TYPE_REDEEM_BALANCE.equals(existingOrder.getType())
                    ? balanceRedemptionResult(existingOrder.getAmount(), user.getWalletBalance()) : R.ok("购买成功");
        }

        String dedupKey = userId + ":" + requestId;
        TaskQueue existingTask = taskQueueService.getOne(new QueryWrapper<TaskQueue>()
                .eq("task_type", OrderPurchaseTaskHandler.TASK_TYPE).eq("dedup_key", dedupKey));
        if (existingTask != null) {
            JSONObject payload = JSONObject.parseObject(existingTask.getPayload());
            return matchesRequest(packageId, redeemCode, payload.getLong("packageId"), payload.getString("redeemCode"))
                    && Objects.equals(renewalState, payload.getString("renewalState"))
                    && previousOrderNo.equals(StringUtils.defaultString(payload.getString("previousOrderNo")))
                    ? R.ok(existingTask.getId()) : R.err(REQUEST_CONFLICT);
        }

        if (renewalStateChanged(user, packageId, renewalState)) {
            return R.err(409, RENEWAL_STATE_CHANGED);
        }
        R repeatConfirmation = requireMatchingReceipt(user.getId(), packageId, redeemCode, previousOrderNo);
        if (repeatConfirmation != null) {
            return repeatConfirmation;
        }

        if (packageId == null) {
            RedeemCode code = redeemCodeService.findByCode(redeemCode);
            if (code == null) {
                return R.err("兑换码不存在");
            }
            if ("balance".equals(code.getType())) {
                return applyBalanceCode(user, code, redeemCode, orderNo);
            }
            packageId = code.getPackageId();
            if (packageId == null) {
                return R.err("兑换码未关联套餐");
            }
        }

        R rejected = precheckPurchase(user, packageId, redeemCode);
        if (rejected != null) {
            return rejected;
        }

        long processing = taskQueueService.count(new QueryWrapper<TaskQueue>()
                .eq("task_type", OrderPurchaseTaskHandler.TASK_TYPE)
                .likeRight("dedup_key", userId + ":")
                .and(w -> w.nested(pending -> pending.eq("status", "PENDING").eq("retry_count", 0))
                        .or(done -> done.eq("status", "SUCCESS").ge("completed_time", submittedAt))));
        if (processing > 0) {
            return R.err("您有一笔订单正在处理中，请稍后再试");
        }

        PackagePlan plan = packagePlanService.getById(packageId);
        JSONObject payload = new JSONObject();
        payload.put("requestId", requestId);
        payload.put("userId", userId);
        payload.put("packageId", packageId);
        payload.put("previousOrderNo", previousOrderNo);
        if (renewalState != null) {
            payload.put("renewalState", renewalState);
        }
        if (StringUtils.isNotBlank(redeemCode)) {
            payload.put("redeemCode", redeemCode.trim());
        }
        payload.put("summary", "用户「" + user.getUser() + "」购买套餐「" + (plan != null ? plan.getName() : "#" + packageId) + "」");
        Long queueId = taskQueueService.enqueue(OrderPurchaseTaskHandler.TASK_TYPE,
                dedupKey, payload.toJSONString(), Collections.emptyList(), null);
        return queueId == null ? R.err("订单登记失败") : R.ok(queueId);
    }

    private static boolean matchesRequest(Long packageId, String redeemCode, Long storedPackageId, String storedRedeemCode) {
        return (packageId == null || packageId.equals(storedPackageId)) && Objects.equals(redeemCode, storedRedeemCode);
    }

    private static String walletOrderNo(Long userId, String requestId) {
        return "QP" + userId + "-" + requestId;
    }

    private static boolean renewalStateChanged(User user, Long packageId, String renewalState) {
        return renewalState != null && (!Objects.equals(user.getPackageId(), packageId)
                || !renewalState.equals(user.renewalState()));
    }

    private R requireMatchingReceipt(Long userId, Long packageId, String redeemCode, String previousOrderNo) {
        QueryWrapper<Order> query = new QueryWrapper<Order>().eq("user_id", userId).isNotNull("paid_time");
        if (redeemCode == null) {
            query.eq("type", ORDER_TYPE_PACKAGE).eq("package_id", packageId).isNull("redeem_code");
        } else {
            query.in("type", ORDER_TYPE_PACKAGE, ORDER_TYPE_REDEEM_BALANCE).eq("redeem_code", redeemCode);
        }
        Order latest = this.getOne(query.orderByDesc("id").last("LIMIT 1 FOR UPDATE"));
        String latestNo = latest == null ? "" : latest.getOrderNo();
        if (latestNo.equals(previousOrderNo)) {
            return null;
        }
        R result = R.err(409, RECEIPT_CHANGED);
        if (latest != null) {
            result.setData(Map.of("previousOrderNo", latestNo, "amount", latest.getAmount(), "paidTime", latest.getPaidTime()));
        }
        return result;
    }

    private R awaitPurchase(Long queueId) {
        long deadline = System.currentTimeMillis() + PURCHASE_WAIT_MS;
        while (System.currentTimeMillis() < deadline) {
            TaskQueue item = taskQueueService.getById(queueId);
            if (item != null) {
                if ("SUCCESS".equals(item.getStatus())) {
                    return R.ok("购买成功");
                }
                if (item.getRetryCount() != null && item.getRetryCount() > 0) {
                    if (RENEWAL_STATE_CHANGED.equals(item.getLastError())) {
                        return R.err(409, RENEWAL_STATE_CHANGED);
                    }
                    if (RECEIPT_CHANGED.equals(item.getLastError())) {
                        return R.err(409, RECEIPT_CHANGED);
                    }
                    return R.err(item.getLastError() != null ? item.getLastError() : "购买失败");
                }
            }
            try {
                Thread.sleep(PURCHASE_POLL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        Map<String, Object> pending = new HashMap<>();
        pending.put("pending", true);
        R result = R.ok(pending);
        result.setMsg("订单处理中，请稍后在「我的订单」查看结果");
        return result;
    }

    /**
     * 提交前的业务预校验，规则与 purchasePackageForUser 一致（不消耗兑换码次数、不扣款）；通过返回 null
     */
    private R precheckPurchase(User user, Long packageId, String redeemCode) {
        if (User.disabledByAdmin(user)) {
            return R.err(ERROR_ACCOUNT_DISABLED);
        }
        PackagePlan packagePlan = packagePlanService.getById(packageId);
        if (packagePlan == null || !isPlanPurchasable(packagePlan, user, redeemCode)) {
            return R.err(ERROR_PACKAGE_NOT_FOUND);
        }
        BigDecimal price = packagePlan.getPrice() != null ? packagePlan.getPrice() : BigDecimal.ZERO;
        if (StringUtils.isNotBlank(redeemCode)) {
            RedeemCode redeemCodeEntity = redeemCodeService.validateRedeemCode(redeemCode, packageId);
            if (redeemCodeEntity == null) {
                return R.err("兑换码无效、不适用于该套餐或已用完");
            }
            price = price.multiply(BigDecimal.valueOf(redeemCodeEntity.getDiscountRatio()))
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }
        BigDecimal balance = user.getWalletBalance() != null ? user.getWalletBalance() : BigDecimal.ZERO;
        if (balance.compareTo(price) < 0) {
            return R.err(ERROR_INSUFFICIENT_BALANCE);
        }
        return null;
    }

    /**
     * 隐藏套餐不能直接购买，否则知道 ID 就能买到内部或免费套餐。
     * 兑换码（后面会校验是否对应这个套餐）和续费当前套餐不受限，否则兑换来的隐藏套餐无法续费。
     */
    static boolean isPlanPurchasable(PackagePlan plan, User user, String redeemCode) {
        return !Integer.valueOf(1).equals(plan.getHidden())
                || StringUtils.isNotBlank(redeemCode)
                || Objects.equals(user.getPackageId(), plan.getId());
    }

    /**
     * 购买/续费套餐的核心逻辑，不依赖 JWT 上下文，供定时任务（如自动续费）等非请求场景直接调用。
     * HTTP 入口 purchasePackage 仅负责从 JWT 解析出 user 后委托到这里，逻辑完全一致。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public R purchasePackageForUser(User user, Long packageId, String redeemCode) {
        return purchasePackageForUser(user, packageId, redeemCode, null, null, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public R purchasePackageForTask(Long taskId, User user, Long packageId, String redeemCode, String requestId,
                                    String renewalState, String previousOrderNo) {
        if (taskId == null) {
            return R.err("订单任务缺少 ID");
        }
        String orderNo = requestId == null ? "QP" + taskId : walletOrderNo(user.getId(), requestId);
        return purchasePackageForUser(user, packageId, redeemCode, orderNo, renewalState, previousOrderNo);
    }

    private R purchasePackageForUser(User user, Long packageId, String redeemCode, String orderNo,
                                     String renewalState, String previousOrderNo) {
        // 管理员禁用的账号付款后也恢复不了，不能扣款；手动购买和自动续费都经过这里
        if (orderNo == null && User.disabledByAdmin(user)) {
            return R.err(ERROR_ACCOUNT_DISABLED);
        }

        PackagePlan packagePlan = packagePlanService.lockPlan(packageId);
        if (orderNo == null && packagePlan == null) {
            return R.err(ERROR_PACKAGE_NOT_FOUND);
        }
        // 锁住用户记录再读最新数据：传入的 user 是事务外查的，并发购买时余额和到期时间都已过期，
        // 会出现只扣一次钱却买到两次，或扣两次钱却只延长一次
        user = lockUser(user.getId());
        if (user == null) {
            return R.err(ERROR_USER_NOT_FOUND);
        }
        if (orderNo != null && this.count(new QueryWrapper<Order>().eq("order_no", orderNo).eq("user_id", user.getId())) > 0) {
            return R.ok("购买成功");
        }
        if (renewalStateChanged(user, packageId, renewalState)) {
            return R.err(409, RENEWAL_STATE_CHANGED);
        }
        if (previousOrderNo != null && requireMatchingReceipt(user.getId(), packageId, redeemCode, previousOrderNo) != null) {
            return R.err(409, RECEIPT_CHANGED);
        }
        if (packagePlan == null) {
            return R.err(ERROR_PACKAGE_NOT_FOUND);
        }
        if (User.disabledByAdmin(user)) {
            return R.err(ERROR_ACCOUNT_DISABLED);
        }
        return applyPackagePurchase(user, packagePlan, redeemCode, orderNo);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public R renewPackageForUser(Long userId, Long packageId, Long expectedExpiry, boolean exhaustedTraffic) {
        PackagePlan plan = packagePlanService.lockPlan(packageId);
        User user = lockUser(userId);
        if (user == null || User.disabledByAdmin(user) || !Integer.valueOf(1).equals(user.getAutoRenew())
                || !Objects.equals(packageId, user.getPackageId()) || !Objects.equals(expectedExpiry, user.getExpTime())
                || (exhaustedTraffic && !user.hasExhaustedRenewableTraffic())) {
            return R.ok();
        }
        if (plan == null || PackagePlan.TYPE_TRAFFIC_STACK.equals(plan.effectiveType())) {
            return R.err(ERROR_PACKAGE_NOT_FOUND);
        }
        if (!exhaustedTraffic && !plan.isTimeRenewalDue(user.getExpTime(), System.currentTimeMillis())) {
            return R.ok();
        }
        R result = applyPackagePurchase(user, plan, null, null);
        return result.getCode() == 0 ? R.ok(plan.getPrice() != null ? plan.getPrice() : BigDecimal.ZERO) : result;
    }

    private User lockUser(Long id) {
        return userService.getOne(new QueryWrapper<User>().eq("id", id).last("FOR UPDATE"));
    }

    private R applyPackagePurchase(User user, PackagePlan packagePlan, String redeemCode, String orderNo) {
        if (!isPlanPurchasable(packagePlan, user, redeemCode)) {
            return R.err(ERROR_PACKAGE_NOT_FOUND);
        }

        Long packageId = packagePlan.getId();
        boolean stackTraffic = PackagePlan.TYPE_TRAFFIC_STACK.equals(packagePlan.effectiveType());
        if (stackTraffic) {
            PackagePlan base = user.getPackageId() == null ? null : packagePlanService.getById(user.getPackageId());
            if (base == null || PackagePlan.TYPE_TRAFFIC_STACK.equals(base.effectiveType()) || User.disabledByExpiry(user)
                    || (user.getExpTime() != null && user.getExpTime() <= System.currentTimeMillis())) {
                return R.err("请先购买或续费主套餐，再加购流量");
            }
            if (Objects.equals(user.getFlow(), UNLIMITED_FLOW)) {
                return R.err("当前套餐不限流量，无需加购");
            }
            if (packagePlan.getTraffic() == null || packagePlan.getTraffic() <= 0) {
                return R.err("加购套餐的流量配置无效");
            }
        }
        BigDecimal price = packagePlan.getPrice() != null ? packagePlan.getPrice() : BigDecimal.ZERO;

        // 校验兑换码（此阶段仅校验，不消耗次数，避免余额不足等后续校验失败时误耗兑换码）
        RedeemCode redeemCodeEntity = null;
        if (StringUtils.isNotBlank(redeemCode)) {
            redeemCodeEntity = redeemCodeService.validateRedeemCode(redeemCode, packageId);
            if (redeemCodeEntity == null) {
                return R.err("兑换码无效、不适用于该套餐或已用完");
            }
            price = price.multiply(BigDecimal.valueOf(redeemCodeEntity.getDiscountRatio()))
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }

        // 条件扣款：余额不足时更新不到记录。这是事务里第一次写入，失败时没有东西需要回滚
        boolean debited = userService.update(null, new UpdateWrapper<User>()
                .eq("id", user.getId())
                .ge("wallet_balance", price)
                .setSql("wallet_balance = wallet_balance - " + price.toPlainString()));
        if (!debited) {
            return R.err(ERROR_INSUFFICIENT_BALANCE);
        }

        // 所有校验通过后，才真正占用兑换码次数（原子扣减，失败说明被并发抢占，抛异常回滚扣款）
        String appliedCode = null;
        if (redeemCodeEntity != null) {
            if (!redeemCodeService.consumeRedeemCode(redeemCodeEntity.getId())) {
                throw new RuntimeException("兑换码已被使用完，请重试");
            }
            appliedCode = redeemCode.trim();
        }

        long currentTime = System.currentTimeMillis();

        User updateUser = new User();
        updateUser.setId(user.getId());
        if (stackTraffic) {
            long currentFlow = user.getFlow() == null ? 0L : user.getFlow();
            long total = Math.addExact(currentFlow, packagePlan.getTraffic());
            updateUser.setFlow(total == UNLIMITED_FLOW ? total + 1 : total);
        } else {
            // 应用套餐：分配用户组、重置流量与转发数配额、延长/设置到期时间
            if (!packagePlan.getGroupIds().isEmpty()) {
                updateUser.setGroupId(packagePlan.getGroupId());
                updateUser.setAdditionalGroupIds(packagePlan.getAdditionalGroupIds() == null ? "" : packagePlan.getAdditionalGroupIds());
            }
            updateUser.setPackageId(packagePlan.getId());
            // 因到期停用的账号购买后恢复；管理员禁用的账号不受影响。已暂停的规则由用户自己恢复
            if (User.disabledByExpiry(user)) {
                updateUser.setStatus(1);
                updateUser.setDisableReason(User.DISABLE_REASON_NONE);
            }
            Long planTraffic = packagePlan.getTraffic();
            updateUser.setFlow(planTraffic == null || planTraffic <= 0 ? UNLIMITED_FLOW : planTraffic);
            updateUser.setInFlow(0L);
            updateUser.setOutFlow(0L);
            Long previousReset = user.getLastFlowResetAt();
            updateUser.setLastFlowResetAt(previousReset == null ? currentTime : Math.max(currentTime, previousReset + 1));
            Integer planMaxRules = packagePlan.getMaxRules();
            updateUser.setNum(planMaxRules == null || planMaxRules <= 0 ? User.UNLIMITED_RULES : planMaxRules);

            // 套餐设置了流量重置（非 -1）时，把重置日与重置时刻写入用户；-1 表示沿用用户当前的重置设置
            if (packagePlan.getFlowResetTime() != null && packagePlan.getFlowResetTime() >= 0) {
                updateUser.setFlowResetTime(packagePlan.getFlowResetTime());
                updateUser.setFlowResetClock(StringUtils.isBlank(packagePlan.getFlowResetClock()) ? "00:00" : packagePlan.getFlowResetClock().trim());
            }

            // 月付按自然月、日付按天，从「当前到期时间与现在中较晚的一个」顺延；不限时流量包设为 9999-09-09 08:09:09
            long baseExpTime = (user.getExpTime() != null && user.getExpTime() > currentTime) ? user.getExpTime() : currentTime;
            updateUser.setExpTime(packagePlan.computeExpTime(baseExpTime));
        }
        updateUser.setUpdatedTime(currentTime);

        boolean userUpdateResult = userService.updateById(updateUser);
        if (!userUpdateResult) {
            throw new RuntimeException("套餐应用失败");
        }

        // 换了套餐：套餐限速随之变化，事务提交后把该用户名下运行中规则的限速刷新到节点（续费同一个套餐则不用）
        if (!stackTraffic && !Objects.equals(user.getPackageId(), packagePlan.getId())) {
            forwardService.refreshLimitsAfterCommit(Collections.singletonList(user.getId().intValue()));
        }
        if (!stackTraffic && packagePlan.getGroupId() != null && packagePlan.getGroupId() > 0
                && !user.getGroupIds().equals(packagePlan.getGroupIds())) {
            WebSocketServer.broadcastProbeVisibilityAfterCommit();
        }

        // 记录订单
        Order order = new Order();
        order.setOrderNo(orderNo == null ? generateOrderNo() : orderNo);
        order.setUserId(user.getId());
        order.setUserName(user.getUser());
        order.setType(ORDER_TYPE_PACKAGE);
        order.setPackageId(packagePlan.getId());
        order.setRedeemCode(appliedCode);
        order.setDisplayName(packagePlan.getName());
        order.setInfo(appliedCode != null
                ? "购买套餐：" + packagePlan.getName() + "（使用兑换码 " + appliedCode + "）"
                : "购买套餐：" + packagePlan.getName());
        order.setAmount(price);
        order.setOrderStatus(ORDER_STATUS_PAID);
        order.setPaidTime(currentTime);
        order.setCreatedTime(currentTime);
        order.setUpdatedTime(currentTime);
        order.setStatus(1);

        boolean orderSaveResult = this.save(order);
        if (!orderSaveResult) {
            throw new RuntimeException("订单创建失败");
        }

        return R.ok("购买成功");
    }

    @Override
    public R redeemCode(String redeemCode, String requestId, String previousOrderNo) {
        if (StringUtils.isBlank(redeemCode)) {
            return R.err("请输入兑换码");
        }

        return submitWalletOrder(null, redeemCode.trim(), requestId, null, previousOrderNo);
    }

    /**
     * 兑换钱包余额：与套餐兑换/购买是完全独立的一条路径，不涉及套餐、用户组、到期时间，
     * 仅原子扣减兑换码剩余次数后为用户钱包加值，并记录一条订单方便对账。
     */
    R applyBalanceCode(User user, RedeemCode redeemCodeEntity, String requestedCode, String orderNo) {
        if (redeemCodeEntity.getAmount() == null || redeemCodeEntity.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            return R.err("兑换码配置有误");
        }
        if (redeemCodeEntity.getUsesRemaining() == null || redeemCodeEntity.getUsesRemaining() <= 0) {
            return R.err("兑换码不存在、已失效或已用完");
        }

        BigDecimal balance = user.getWalletBalance() == null ? BigDecimal.ZERO : user.getWalletBalance();
        if (balance.add(redeemCodeEntity.getAmount()).compareTo(User.WALLET_LIMIT) > 0) {
            return R.err("兑换后钱包余额不能超过 99999999.99 元");
        }
        // 原子扣减，避免并发重复兑换
        if (!redeemCodeService.consumeRedeemCode(redeemCodeEntity.getId())) {
            return R.err("兑换码已被使用完，请重试");
        }

        long currentTime = System.currentTimeMillis();
        // 原子加值：写回读到的余额会覆盖同时发生的充值或购买
        boolean credited = userService.update(null, new UpdateWrapper<User>()
                .eq("id", user.getId())
                .setSql("wallet_balance = wallet_balance + " + redeemCodeEntity.getAmount().toPlainString())
                .set("updated_time", currentTime));
        if (!credited) {
            throw new RuntimeException("余额更新失败");
        }
        BigDecimal newBalance = userService.getById(user.getId()).getWalletBalance();

        Order order = new Order();
        order.setOrderNo(orderNo);
        order.setUserId(user.getId());
        order.setUserName(user.getUser());
        order.setType(ORDER_TYPE_REDEEM_BALANCE);
        order.setRedeemCode(requestedCode);
        order.setInfo("兑换码充值余额（" + redeemCodeEntity.getAmount() + " 元）");
        order.setAmount(redeemCodeEntity.getAmount());
        order.setOrderStatus(ORDER_STATUS_PAID);
        order.setPaidTime(currentTime);
        order.setCreatedTime(currentTime);
        order.setUpdatedTime(currentTime);
        order.setStatus(1);

        boolean orderSaveResult = this.save(order);
        if (!orderSaveResult) {
            throw new RuntimeException("订单创建失败");
        }

        // R.ok(Object) 是把参数写进 .data 而不是 .msg（这是本项目 R 的既有约定），
        // 这里直接返回结构化数据，让前端能可靠读到兑换到账金额，而不是依赖一段拼好的文案字符串
        return balanceRedemptionResult(redeemCodeEntity.getAmount(), newBalance);
    }

    private static R balanceRedemptionResult(BigDecimal amount, BigDecimal newBalance) {
        Map<String, Object> result = new HashMap<>();
        result.put("type", "balance");
        result.put("amount", amount);
        result.put("newBalance", newBalance);
        return R.ok(result);
    }

    @Override
    public R getOrders() {
        Integer userId = JwtUtil.getUserIdFromToken();

        List<Order> orders = this.list(new QueryWrapper<Order>()
                .eq("user_id", userId)
                .eq("status", 1)
                .orderByDesc("created_time"));

        return R.ok(orders);
    }

    @Override
    public R getAllOrdersForAdmin() {
        List<Order> orders = this.list(new QueryWrapper<Order>().eq("status", 1).orderByDesc("created_time"));
        return R.ok(orders);
    }

    @Override
    public R previewManualOrder(ManualEntryDto dto) {
        User user = manualEntryUser(dto.userId(), false);
        if (user == null) return R.err(ERROR_USER_NOT_FOUND);
        if (dto.amount().signum() == 0) return R.err("记账金额不能为零");
        BigDecimal before = user.getWalletBalance();
        BigDecimal after = before.add(dto.amount());
        if (after.compareTo(User.WALLET_LIMIT) > 0) return R.err("钱包余额不能超过 99999999.99 元");
        return R.ok(Map.of("userName", StringUtils.defaultString(user.getUser()), "before", before.stripTrailingZeros().toPlainString(),
                "after", after.stripTrailingZeros().toPlainString(), "requestId", java.util.UUID.randomUUID()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public R manualCreateOrder(ManualEntryDto dto) {
        if (dto.expectedBalance() == null || dto.requestId() == null) return R.err("请先预览钱包余额");
        if (dto.amount().signum() == 0) return R.err("记账金额不能为零");
        User user = manualEntryUser(dto.userId(), true);
        if (user == null) return R.err(ERROR_USER_NOT_FOUND);

        String orderNo = "MW-" + dto.requestId();
        String info = StringUtils.trimToEmpty(dto.info());
        Order previous = getOne(new QueryWrapper<Order>().eq("order_no", orderNo));
        if (previous != null) {
            if (WALLET_MANUAL.equals(previous.getType()) && user.getId().equals(previous.getUserId())
                    && dto.amount().compareTo(previous.getAmount()) == 0 && info.equals(previous.getInfo())) {
                return R.ok("已记账");
            }
            return R.err("记账请求已变更，请重新预览");
        }
        BigDecimal before = user.getWalletBalance();
        if (before.compareTo(dto.expectedBalance()) != 0) return R.err("钱包余额已变化，请重新预览");
        BigDecimal after = before.add(dto.amount());
        if (after.signum() < 0) return R.err("钱包余额不足");
        if (dto.amount().signum() > 0) {
            // 待支付充值即使已从列表隐藏，仍可能收到支付回调。
            BigDecimal reserved = baseMapper.pendingRechargeTotal(user.getId());
            if (after.add(reserved).compareTo(User.WALLET_LIMIT) > 0) {
                return R.err("钱包余额与待支付充值合计不能超过 99999999.99 元");
            }
        }
        if (!userService.update(null, new UpdateWrapper<User>().eq("id", user.getId())
                .set("wallet_balance", after).set("updated_time", System.currentTimeMillis()))) {
            throw new IllegalStateException("钱包余额更新失败");
        }
        return saveManualRecord(user, info, dto.amount(), WALLET_MANUAL, orderNo);
    }

    @Override
    public R getInviteRecords() {
        return R.ok(this.list(new QueryWrapper<Order>().eq("status", 1).in("type", INVITE_TYPES)
                .orderByDesc("created_time", "id")));
    }

    private User manualEntryUser(Long userId, boolean lock) {
        QueryWrapper<User> query = new QueryWrapper<User>().select("id", "`user`", "wallet_balance").eq("id", userId);
        if (lock) query.last("FOR UPDATE");
        return userService.getOne(query);
    }

    @Override
    public R previewInviteRecord(ManualEntryDto dto) {
        User user = manualEntryUser(dto.userId(), false);
        if (user == null) return R.err(ERROR_USER_NOT_FOUND);
        if (dto.amount().signum() == 0) return R.err("记账金额不能为零");
        BigDecimal before = baseMapper.commissionBalance(user.getId());
        BigDecimal after = before.add(dto.amount());
        return R.ok(Map.of("userName", StringUtils.defaultString(user.getUser()), "before", before.stripTrailingZeros().toPlainString(),
                "after", after.stripTrailingZeros().toPlainString()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public R createInviteRecord(ManualEntryDto dto) {
        if (dto.expectedBalance() == null) return R.err("请先预览佣金余额");
        if (dto.amount().signum() == 0) return R.err("记账金额不能为零");
        // 与自动返佣按相同顺序锁定用户，串行校验并记账。
        User user = manualEntryUser(dto.userId(), true);
        if (user == null) return R.err(ERROR_USER_NOT_FOUND);
        BigDecimal before = baseMapper.commissionBalance(user.getId());
        if (before.compareTo(dto.expectedBalance()) != 0) return R.err("佣金余额已变化，请重新预览");
        if (before.add(dto.amount()).signum() < 0) return R.err("佣金余额不足");
        return saveManualRecord(user, StringUtils.trimToEmpty(dto.info()), dto.amount(), INVITE_MANUAL, generateOrderNo());
    }

    @Override
    public R archiveInviteRecords(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return R.err("请选择要删除的邀请记录");
        // 保留返佣凭证，避免影响待入账重试和首次返佣判断。
        boolean archived = this.update(new UpdateWrapper<Order>().in("id", ids)
                .in("type", INVITE_TYPES).eq("status", 1).set("status", 0));
        return archived ? R.ok("删除成功") : R.err("未找到可删除的邀请记录");
    }

    private R saveManualRecord(User user, String info, BigDecimal amount, String type, String orderNo) {
        long currentTime = System.currentTimeMillis();
        Order order = new Order();
        order.setOrderNo(orderNo);
        order.setUserId(user.getId());
        order.setUserName(user.getUser());
        order.setType(type);
        order.setInfo(info);
        order.setAmount(amount);
        order.setOrderStatus(ORDER_STATUS_PAID);
        order.setPaidTime(currentTime);
        order.setCreatedTime(currentTime);
        order.setUpdatedTime(currentTime);
        order.setStatus(1);

        boolean result = this.save(order);
        if (!result) {
            throw new RuntimeException("订单创建失败");
        }

        return R.ok("创建成功");
    }

    @Override
    @Transactional
    public R batchDeleteOrders(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return R.err("请选择要删除的订单");
        }
        // Keep payment and wallet receipts available for callbacks and retries after removal from order lists.
        List<String> receiptTypes = List.of(ORDER_TYPE_RECHARGE, ORDER_TYPE_PACKAGE, ORDER_TYPE_REDEEM_BALANCE, "invite_commission", INVITE_MANUAL, WALLET_MANUAL);
        boolean archived = this.update(new UpdateWrapper<Order>().in("id", ids)
                .in("type", receiptTypes).eq("status", 1).set("status", 0));
        boolean removed = this.remove(new QueryWrapper<Order>().in("id", ids).notIn("type", receiptTypes));
        return archived || removed ? R.ok("删除成功") : R.err("删除失败");
    }

    @Override
    @Transactional
    public R updateOrderStatus(Long id, Integer orderStatus) {
        if (orderStatus == null || (orderStatus != ORDER_STATUS_PENDING && orderStatus != ORDER_STATUS_PAID && orderStatus != ORDER_STATUS_CANCELLED)) {
            return R.err("状态值不正确");
        }

        Order order = this.getById(id);
        if (order == null) {
            return R.err("订单不存在");
        }

        if (WALLET_MANUAL.equals(order.getType())) return R.err("钱包记账已生效，不能更改状态");
        if (INVITE_TYPES.contains(order.getType())) return R.err("邀请记录不能手动更改状态");
        if (ORDER_TYPE_RECHARGE.equals(order.getType())) {
            Integer current = order.getOrderStatus();
            // 已支付的充值订单不能改回：余额不会退回，之后再标记已支付或网关重发通知都会再加一次钱
            if (current != null && current == ORDER_STATUS_PAID && orderStatus != ORDER_STATUS_PAID) {
                return R.err("已支付的充值订单不能修改状态");
            }
            if (orderStatus == ORDER_STATUS_PENDING && !Integer.valueOf(ORDER_STATUS_PENDING).equals(current)) {
                User user = userService.getOne(new QueryWrapper<User>().eq("id", order.getUserId()).last("FOR UPDATE"));
                if (user == null || User.disabledByAdmin(user)) {
                    return R.err("账号不可充值");
                }
            }
            if (orderStatus == ORDER_STATUS_PAID) {
                // 待支付改为已支付：委托给充值服务，与网关回调走相同的原子更新+钱包加值逻辑
                if (current != null && current == ORDER_STATUS_PENDING) {
                    return rechargeService.markOrderPaidManually(id);
                }
                // 其他状态直接改成已支付不会给钱包加值，订单和余额就对不上了
                if (current == null || current != ORDER_STATUS_PAID) {
                    return R.err("已取消的充值订单请先改回待支付，再标记为已支付");
                }
            }
        }

        // 只在状态没变时更新：否则网关回调刚把订单改成已支付，这里又会用旧判断把它改回去
        UpdateWrapper<Order> update = new UpdateWrapper<Order>().eq("id", id)
                .set("order_status", orderStatus)
                .set("updated_time", System.currentTimeMillis());
        if (order.getOrderStatus() != null) {
            update.eq("order_status", order.getOrderStatus());
        }
        boolean result = this.update(update);
        return result ? R.ok("状态已更新") : R.err("订单状态已变化，请刷新后重试");
    }

    private String generateOrderNo() {
        return System.currentTimeMillis() + String.valueOf(ThreadLocalRandom.current().nextInt(1000, 9999));
    }
}
