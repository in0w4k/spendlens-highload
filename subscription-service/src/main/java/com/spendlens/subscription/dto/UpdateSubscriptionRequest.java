package com.spendlens.subscription.dto;

import java.math.BigDecimal;

public record UpdateSubscriptionRequest(
        String userId,
        String merchant,
        Integer billingDay,
        BigDecimal amount,
        String status
) {
}
