package com.spendlens.debt.dto;

import java.math.BigDecimal;

public record CreateDebtRequest(
        String userId,
        String friendName,
        BigDecimal amount,
        String currency,
        String note
) {
}
