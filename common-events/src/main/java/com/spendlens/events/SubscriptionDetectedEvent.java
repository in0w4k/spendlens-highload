package com.spendlens.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SubscriptionDetectedEvent(
        String eventId,
        String eventType,
        String userId,
        String merchant,
        BigDecimal amount,
        String currency,
        int occurrencesCount,
        LocalDate nextChargeDate,
        String message,
        Instant occurredAt,
        Integer schemaVersion
) {
    public SubscriptionDetectedEvent {
        if (schemaVersion == null) {
            schemaVersion = 1;
        }
    }

    public SubscriptionDetectedEvent(
            String eventId,
            String eventType,
            String userId,
            String merchant,
            BigDecimal amount,
            String currency,
            int occurrencesCount,
            LocalDate nextChargeDate,
            String message,
            Instant occurredAt
    ) {
        this(eventId, eventType, userId, merchant, amount, currency, occurrencesCount, nextChargeDate, message, occurredAt, 1);
    }
}
