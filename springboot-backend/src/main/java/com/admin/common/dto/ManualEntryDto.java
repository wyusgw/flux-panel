package com.admin.common.dto;

import java.math.BigDecimal;
import javax.validation.constraints.*;

public record ManualEntryDto(
        @NotNull @Positive Long userId,
        @Size(max = 500) String info,
        @NotNull @Digits(integer = 8, fraction = 2) BigDecimal amount,
        @Digits(integer = 18, fraction = 2) BigDecimal expectedBalance,
        java.util.UUID requestId
) {}
