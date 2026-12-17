package com.spendlens.debt.dto;

import java.math.BigDecimal;

public record CreateRepaymentRequest(
        String userId,
        String friendName,
        BigDecimal amount,
        String note
) {
}
