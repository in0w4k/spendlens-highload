package com.spendlens.events;

import java.math.BigDecimal;
import java.time.Instant;

public record BudgetRiskDetectedEvent(
        String eventId,
        String eventType,
        String userId,
        String category,
        BigDecimal personalShare,
        BigDecimal monthlySpent,
        BigDecimal monthlyLimit,
        BigDecimal projectedMonthlySpend,
        Integer estimatedDaysLeft,
        String riskType,
        String message,
        Instant occurredAt
) {
}
