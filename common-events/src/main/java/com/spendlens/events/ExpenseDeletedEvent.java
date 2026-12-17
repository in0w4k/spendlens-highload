package com.spendlens.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

public record ExpenseDeletedEvent(
        String eventId,
        String eventType,
        Long expenseId,
        String userId,
        BigDecimal amount,
        String currency,
        String category,
        String merchant,
        BigDecimal personalShare,
        Map<String, BigDecimal> debtorShares,
        Instant occurredAt
) {
}
