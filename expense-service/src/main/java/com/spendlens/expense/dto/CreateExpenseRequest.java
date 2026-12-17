package com.spendlens.expense.dto;

import java.math.BigDecimal;
import java.util.List;

public record CreateExpenseRequest(
        String userId,
        String rawText,
        BigDecimal amount,
        String currency,
        String category,
        String merchant,
        String description,
        List<String> sharedWith
) {
}
