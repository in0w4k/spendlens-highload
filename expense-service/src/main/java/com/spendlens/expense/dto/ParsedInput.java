package com.spendlens.expense.dto;

import java.math.BigDecimal;
import java.util.Map;

public record ParsedInput(
        String intent,
        BigDecimal amount,
        String currency,
        String category,
        String merchant,
        String description,
        BigDecimal personalShare,
        Map<String, BigDecimal> debtorShares,
        String repaymentFrom,
        Integer billingDay,
        String replyHint,
        String source
) {
}
