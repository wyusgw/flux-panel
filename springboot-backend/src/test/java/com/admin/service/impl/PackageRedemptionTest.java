package com.admin.service.impl;

import com.admin.common.dto.PackagePlanDto;
import com.admin.common.dto.PackagePlanUpdateDto;
import com.admin.common.dto.RedeemCodeBatchDto;
import com.admin.entity.PackagePlan;
import com.admin.mapper.RedeemCodeMapper;
import com.admin.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.validation.Validation;
import javax.validation.Validator;
import javax.validation.ValidatorFactory;
import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PackageRedemptionTest {
    @Test
    void currencyFitsTheDatabasePrecisionOnCreateAndUpdate() {
        try (ValidatorFactory factory = Validation.buildDefaultValidatorFactory()) {
            Validator validator = factory.getValidator();
            for (String input : List.of("0.001", "100000000", "0.01", "99999999.99")) {
                BigDecimal amount = new BigDecimal(input);
                boolean valid = input.equals("0.01") || input.equals("99999999.99");
                assertEquals(valid, validator.validateValue(PackagePlanDto.class, "price", amount).isEmpty());
                assertEquals(valid, validator.validateValue(PackagePlanUpdateDto.class, "price", amount).isEmpty());
                assertEquals(valid, validator.validateValue(RedeemCodeBatchDto.class, "amount", amount).isEmpty());
            }
        }
    }

    @Test
    void singleAndBatchDeletionCheckRemainingCodesBeforeRemovingPlans() {
        PackagePlanServiceImpl service = spy(new PackagePlanServiceImpl());
        RedeemCodeMapper codes = mock(RedeemCodeMapper.class);
        ReflectionTestUtils.setField(service, "userService", mock(UserService.class));
        ReflectionTestUtils.setField(service, "redeemCodeMapper", codes);
        PackagePlan plan = new PackagePlan();
        plan.setId(7L);
        doReturn(plan).when(service).lockPlan(7L);
        doReturn(List.of(plan)).when(service).list(any());
        doReturn(true).when(service).removeByIds(anyCollection());
        when(codes.selectCount(any())).thenReturn(1, 1, 0);

        assertNotEquals(0, service.deletePackagePlan(7L).getCode());
        assertNotEquals(0, service.batchDeletePackagePlans(List.of(7L)).getCode());
        verify(service, never()).removeByIds(anyCollection());
        assertEquals(0, service.deletePackagePlan(7L).getCode());
        verify(service).removeByIds(List.of(7L));
    }
}
