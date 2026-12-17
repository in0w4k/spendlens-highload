package com.spendlens.expense.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OutboxStatusResponse(
        long pendingCount,
        long publishedCount,
        List<OutboxItemSummary> recent
) {
    public record OutboxItemSummary(
            UUID id,
            String aggregateId,
            String topic,
            String eventType,
            String status,
            Instant createdAt,
            Instant publishedAt
    ) {
    }
}
