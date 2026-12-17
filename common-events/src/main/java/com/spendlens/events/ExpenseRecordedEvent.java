package com.spendlens.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ExpenseRecordedEvent(
        String eventId,
        String eventType,
        Long expenseId,
        String userId,
        BigDecimal amount,
        String currency,
        String category,
        String merchant,
        String description,
        List<String> sharedWith,
        BigDecimal personalShare,
        Map<String, BigDecimal> debtorShares,
        Integer billingDay,
        Instant occurredAt,
        Integer schemaVersion
) {
    public ExpenseRecordedEvent {
        if (schemaVersion == null) {
            schemaVersion = 1;
        }
    }

    public ExpenseRecordedEvent(
            String eventId,
            String eventType,
            Long expenseId,
            String userId,
            BigDecimal amount,
            String currency,
            String category,
            String merchant,
            String description,
            List<String> sharedWith,
            BigDecimal personalShare,
            Map<String, BigDecimal> debtorShares,
            Integer billingDay,
            Instant occurredAt
    ) {
        this(eventId, eventType, expenseId, userId, amount, currency, category, merchant, description, sharedWith, personalShare, debtorShares, billingDay, occurredAt, 1);
    }
}
