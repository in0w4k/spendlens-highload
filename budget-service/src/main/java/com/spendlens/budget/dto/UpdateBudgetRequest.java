package com.spendlens.budget.dto;

import java.math.BigDecimal;

public record UpdateBudgetRequest(
        String userId,
        String category,
        BigDecimal monthlyLimit,
        String currency
) {
}
