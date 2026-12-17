package com.spendlens.debt.dto;

import java.math.BigDecimal;

public record UpdateDebtRequest(
        String friendName,
        BigDecimal remainingBalance
) {
}
