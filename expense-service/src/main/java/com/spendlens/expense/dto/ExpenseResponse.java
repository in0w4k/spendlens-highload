package com.spendlens.expense.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ExpenseResponse(
        Long id,
        String userId,
        BigDecimal amount,
        String currency,
        String category,
        String merchant,
        String description,
        List<String> sharedWith,
        BigDecimal personalShare,
        Map<String, BigDecimal> debtorShares,
        String parsedBy,
        Instant createdAt
) {
}
