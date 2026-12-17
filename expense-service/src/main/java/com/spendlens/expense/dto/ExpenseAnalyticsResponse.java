package com.spendlens.expense.dto;

import java.math.BigDecimal;
import java.util.List;

public record ExpenseAnalyticsResponse(
        String userId,
        String month,
        String fromDate,
        String toDate,
        List<String> availableMonths,
        long totalTransactions,
        BigDecimal totalPersonalSpent,
        List<CategorySummary> byCategory,
        List<DailyTrend> dailyTrend
) {
    public record CategorySummary(
            String category,
            long txCount,
            BigDecimal totalSpent,
            BigDecimal avgSpent,
            BigDecimal sharePercent
    ) {
    }

    public record DailyTrend(
            String day,
            long txCount,
            BigDecimal dailySpent,
            BigDecimal cumulativeSpent
    ) {
    }
}
