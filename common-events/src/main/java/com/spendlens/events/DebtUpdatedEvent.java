package com.spendlens.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DebtUpdatedEvent(
        String eventId,
        String eventType,
        String userId,
        String friendName,
        BigDecimal deltaAmount,
        BigDecimal remainingBalance,
        String currency,
        String status,
        String message,
        Instant occurredAt,
        Integer schemaVersion
) {
    public DebtUpdatedEvent {
        if (schemaVersion == null) {
            schemaVersion = 1;
        }
    }

    public DebtUpdatedEvent(
            String eventId,
            String eventType,
            String userId,
            String friendName,
            BigDecimal deltaAmount,
            BigDecimal remainingBalance,
            String currency,
            String status,
            String message,
            Instant occurredAt
    ) {
        this(eventId, eventType, userId, friendName, deltaAmount, remainingBalance, currency, status, message, occurredAt, 1);
    }
}
