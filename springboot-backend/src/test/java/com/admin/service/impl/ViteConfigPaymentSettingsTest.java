package com.admin.service.impl;

import com.admin.entity.Order;
import com.admin.entity.ViteConfig;
import com.admin.mapper.OrderMapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ViteConfigPaymentSettingsTest {
    private static final String CHANNELS = RechargeServiceImpl.CONFIG_PAYMENT_CHANNELS;
    private static final String MINIMUM = RechargeServiceImpl.CONFIG_PAYMENT_MIN_AMOUNT;
    private static final String CHANNEL = """
            {"id":"epay-1","name":"易支付","type":"epay","enabled":true,
             "config":{"url":"https://example.test","pid":"fixture","secret":"test"}}
            """;

    @Test
    void rejectsMalformedChannelsAndInvalidMinimumBeforeTheTransaction() {
        var transaction = mock(TransactionTemplate.class);
        var service = new ViteConfigServiceImpl();
        ReflectionTestUtils.setField(service, "transactionTemplate", transaction);
        for (String invalid : List.of("[", "{}", "[null]", "[] {}", "[{'name':'test'}]",
                "[" + CHANNEL.replace("fixture", "  ") + "]",
                "[" + CHANNEL + "," + CHANNEL + "]",
                "[" + CHANNEL.replace("epay", "tokenpay").replace("\"url\"", "\"currency\":\"" + "😀".repeat(21) + "\",\"url\"") + "]",
                "[" + CHANNEL.replace("\"enabled\":true", "\"enabled\":true,\"payTypes\":[\"alipay\",\"wxpay\"]") + "]",
                "[" + CHANNEL.replace("易支付", "😀".repeat(101)) + "]")) {
            assertNotEquals(0, service.updateConfigs(Map.of(CHANNELS, invalid)).getCode());
        }
        for (String invalid : List.of("abc", "-1", "1.001", "100000000", "1e2")) {
            assertNotEquals(0, service.updateConfigs(Map.of(MINIMUM, invalid)).getCode());
        }
        verifyNoInteractions(transaction);
    }

    @Test
    void overwritesBrokenLegacyJsonWithValidPaymentSettings() {
        ViteConfig existing = new ViteConfig();
        existing.setName(CHANNELS);
        existing.setValue("[");
        var service = serviceWithCurrent(existing);
        doReturn(true).when(service).updateById(existing);
        doReturn(true).when(service).save(any(ViteConfig.class));

        String valid = "[" + CHANNEL.replace("易支付", "😀".repeat(100)) + "]";
        Map<String, String> settings = new LinkedHashMap<>();
        settings.put(CHANNELS, valid);
        settings.put(MINIMUM, " 10.25 ");
        assertEquals(0, service.updateConfigs(settings).getCode());
        assertEquals(valid, existing.getValue());
        verify(service).updateById(existing);
    }

    @Test
    void stillProtectsPendingOrdersWhenRepairingAnArrayWithInvalidEntries() {
        ViteConfig existing = new ViteConfig();
        existing.setName(CHANNELS);
        existing.setValue("[null," + CHANNEL + "]");
        var service = serviceWithCurrent(existing);
        var orders = mock(OrderMapper.class);
        when(orders.selectList(any())).thenReturn(List.of(new Order()));
        ReflectionTestUtils.setField(service, "orderMapper", orders);

        assertNotEquals(0, service.updateConfigs(Map.of(CHANNELS, "[]")).getCode());
        verify(orders).selectList(any());
        verify(service, never()).updateById(any(ViteConfig.class));
    }

    private ViteConfigServiceImpl serviceWithCurrent(ViteConfig existing) {
        var transaction = mock(TransactionTemplate.class);
        when(transaction.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        var service = spy(new ViteConfigServiceImpl());
        ReflectionTestUtils.setField(service, "transactionTemplate", transaction);
        doReturn(existing, existing, null).when(service).getOne(any(Wrapper.class));
        return service;
    }
}
