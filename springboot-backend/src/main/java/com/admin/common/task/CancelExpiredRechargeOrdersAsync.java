package com.admin.common.task;

import com.admin.entity.Order;
import com.admin.service.OrderService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
public class CancelExpiredRechargeOrdersAsync {

    static final long PAYMENT_WINDOW_MILLIS = TimeUnit.MINUTES.toMillis(10);
    private static final int BATCH_SIZE = 200;

    @Resource
    private OrderService orderService;

    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void cancelExpiredOrders() {
        long cutoff = System.currentTimeMillis() - PAYMENT_WINDOW_MILLIS;
        List<Order> expired = orderService.list(new QueryWrapper<Order>()
                .select("id")
                .eq("type", "recharge")
                .eq("status", 1)
                .eq("order_status", 0)
                .le("created_time", cutoff)
                .orderByAsc("created_time")
                .last("LIMIT " + BATCH_SIZE));

        long now = System.currentTimeMillis();
        for (Order order : expired) {
            boolean cancelled = orderService.update(new UpdateWrapper<Order>()
                    .eq("id", order.getId())
                    .eq("type", "recharge")
                    .eq("status", 1)
                    .eq("order_status", 0)
                    .le("created_time", cutoff)
                    .set("order_status", 2)
                    .set("updated_time", now));
            if (cancelled) {
                log.info("充值订单超过10分钟未支付，已自动取消：orderId={}", order.getId());
            }
        }
    }
}
