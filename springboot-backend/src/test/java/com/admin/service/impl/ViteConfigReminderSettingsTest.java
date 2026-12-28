package com.admin.service.impl;

import com.admin.entity.ViteConfig;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ViteConfigReminderSettingsTest {
    @Test
    void rejectsInvalidReminderSettingsBeforeSavingAnyPartOfTheBatch() {
        TransactionTemplate transaction = mock(TransactionTemplate.class);
        ViteConfigServiceImpl service = new ViteConfigServiceImpl();
        ReflectionTestUtils.setField(service, "transactionTemplate", transaction);
        for (Map<String, String> invalid : List.of(
                Map.of("telegram_reminder_hour", "24", "telegram_tpl_device_online", "new template"),
                Map.of("telegram_reminder_hour", "9.5"),
                Map.of("telegram_notification_language", "invalid"),
                Map.of("telegram_expiry_reminder_days", "0"),
                Map.of("telegram_flow_reminder_percent", "101"),
                Map.of("telegram_flow_reminder_percent", "NaN"))) {
            assertNotEquals(0, service.updateConfigs(invalid).getCode());
        }
        verifyNoInteractions(transaction);
    }

    @Test
    void savesMidnightAndFractionalThresholds() {
        TransactionTemplate transaction = mock(TransactionTemplate.class);
        when(transaction.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        ViteConfigServiceImpl service = spy(new ViteConfigServiceImpl());
        ReflectionTestUtils.setField(service, "transactionTemplate", transaction);
        doReturn(null).when(service).getOne(any(Wrapper.class));
        Map<String, String> saved = new HashMap<>();
        doAnswer(invocation -> {
            ViteConfig config = invocation.getArgument(0);
            saved.put(config.getName(), config.getValue());
            return true;
        }).when(service).save(any(ViteConfig.class));

        Map<String, String> settings = Map.of("telegram_reminder_hour", "0",
                "telegram_expiry_reminder_days", "1", "telegram_flow_reminder_percent", "99.5");
        assertEquals(0, service.updateConfigs(settings).getCode());
        assertEquals(settings, saved);
    }
}
