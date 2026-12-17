package com.spendlens.events;

import java.math.BigDecimal;
import java.time.Instant;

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
        Instant occurredAt
) {
}
