package com.admin.common.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import java.math.BigDecimal;

@Data
public class RechargeDto {

    @NotNull(message = "充值金额不能为空")
    private BigDecimal amount;

    @NotBlank(message = "请选择支付渠道")
    private String channelId;

    /** 易支付的可选付款方式参数，须与渠道设置一致。留空使用渠道设置。 */
    private String payType;

    /** Display language for the gateway subject, independent of order identity. */
    private String language;

    private String requestId;

    private String replaceCancelledOrderNo;
}
