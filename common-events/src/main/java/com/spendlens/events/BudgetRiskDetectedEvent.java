package com.spendlens.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;

@JsonIgnoreProperties(ignoreUnknown = true)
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
        Instant occurredAt,
        Integer schemaVersion
) {
    public BudgetRiskDetectedEvent {
        if (schemaVersion == null) {
            schemaVersion = 1;
        }
    }

    public BudgetRiskDetectedEvent(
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
        this(eventId, eventType, userId, category, personalShare, monthlySpent, monthlyLimit, projectedMonthlySpend, estimatedDaysLeft, riskType, message, occurredAt, 1);
    }
}
