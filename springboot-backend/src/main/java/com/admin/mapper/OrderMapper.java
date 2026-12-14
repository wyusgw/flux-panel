package com.admin.mapper;

import com.admin.entity.Order;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;

public interface OrderMapper extends BaseMapper<Order> {
    @Select("SELECT COALESCE(SUM(amount), 0) FROM orders WHERE user_id = #{userId} "
            + "AND type = 'recharge' AND order_status = 0")
    BigDecimal pendingRechargeTotal(@Param("userId") Long userId);

    // 封存只隐藏记录，已入账的佣金仍计入余额。
    @Select("SELECT COALESCE(SUM(amount), 0) FROM orders WHERE user_id = #{userId} "
            + "AND type IN ('invite_commission','invite_manual') AND order_status = 1")
    BigDecimal commissionBalance(@Param("userId") Long userId);
}
