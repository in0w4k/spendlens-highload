package com.spendlens.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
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
        Instant occurredAt,
        Integer schemaVersion
) {
    public ExpenseDeletedEvent {
        if (schemaVersion == null) {
            schemaVersion = 1;
        }
    }

    public ExpenseDeletedEvent(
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
        this(eventId, eventType, expenseId, userId, amount, currency, category, merchant, personalShare, debtorShares, occurredAt, 1);
    }
}
