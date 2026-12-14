package com.admin.controller;

import com.admin.common.aop.LogAnnotation;
import com.admin.common.annotation.RequireRole;
import com.admin.common.dto.ManualEntryDto;
import com.admin.common.lang.R;
import com.admin.service.OrderService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * 订单前端控制器
 * </p>
 *
 * @author QAQ
 * @since 2026-09-21
 */
@RestController
@RequestMapping("/api/v1/order")
@CrossOrigin
public class OrderController extends BaseController {

    @Autowired
    private OrderService orderService;

    @LogAnnotation
    @PostMapping("/purchase")
    public R purchase(@RequestBody Map<String, Object> params) {
        Long packageId = Long.valueOf(params.get("packageId").toString());
        Object redeemCodeObj = params.get("redeemCode");
        String redeemCode = redeemCodeObj != null ? redeemCodeObj.toString() : null;
        if (params.containsKey("renewalState") && !(params.get("renewalState") instanceof String)) {
            return R.err("续费状态无效，请刷新后确认");
        }
        return orderService.purchasePackage(packageId, redeemCode, stringValue(params, "requestId"),
                stringValue(params, "renewalState"), stringValue(params, "previousOrderNo"));
    }

    @LogAnnotation
    @PostMapping("/redeem")
    public R redeem(@RequestBody Map<String, Object> params) {
        Object codeObj = params.get("redeemCode");
        String redeemCode = codeObj != null ? codeObj.toString() : null;
        return orderService.redeemCode(redeemCode, stringValue(params, "requestId"), stringValue(params, "previousOrderNo"));
    }

    private static String stringValue(Map<String, Object> params, String key) {
        return params.get(key) instanceof String value ? value : null;
    }

    @LogAnnotation
    @PostMapping("/list")
    public R list() {
        return orderService.getOrders();
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/admin/list")
    public R adminList() {
        return orderService.getAllOrdersForAdmin();
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/invite/list")
    public R inviteList() {
        return orderService.getInviteRecords();
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/invite/preview")
    public R invitePreview(@Valid @RequestBody ManualEntryDto dto) {
        return orderService.previewInviteRecord(dto);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/invite/manualCreate")
    public R inviteManualCreate(@Valid @RequestBody ManualEntryDto dto) {
        return orderService.createInviteRecord(dto);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/invite/batchDelete")
    public R inviteBatchDelete(@RequestBody List<Long> ids) {
        return orderService.archiveInviteRecords(ids);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/manualPreview")
    public R manualPreview(@Valid @RequestBody ManualEntryDto dto) {
        return orderService.previewManualOrder(dto);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/manualCreate")
    public R manualCreate(@Valid @RequestBody ManualEntryDto dto) {
        return orderService.manualCreateOrder(dto);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/updateStatus")
    public R updateStatus(@RequestBody Map<String, Object> params) {
        Long id = Long.valueOf(params.get("id").toString());
        Integer orderStatus = Integer.valueOf(params.get("orderStatus").toString());
        return orderService.updateOrderStatus(id, orderStatus);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/batchDelete")
    public R batchDelete(@RequestBody Map<String, Object> params) {
        @SuppressWarnings("unchecked")
        List<Object> rawIds = (List<Object>) params.get("ids");
        List<Long> ids = rawIds == null ? null : rawIds.stream().map(id -> Long.valueOf(id.toString())).collect(java.util.stream.Collectors.toList());
        return orderService.batchDeleteOrders(ids);
    }
}
