package com.spendlens.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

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
        Instant occurredAt
) {
}
