package com.spendlens.expense.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.spendlens.events.proto.ExpenseProtoCodec;
import com.spendlens.expense.dto.EncodingBenchmarkResponse;
import com.spendlens.expense.dto.ExpenseAnalyticsResponse;
import com.spendlens.expense.dto.ExpenseResponse;
import com.spendlens.expense.entity.Expense;
import com.spendlens.expense.repository.ExpenseRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.List;

@Service
public class ExpenseAnalyticsService {

    private final JdbcTemplate jdbcTemplate;
    private final ExpenseRepository expenseRepository;
    private final ObjectMapper objectMapper;

    public ExpenseAnalyticsService(
            JdbcTemplate jdbcTemplate,
            ExpenseRepository expenseRepository,
            ObjectMapper objectMapper
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.expenseRepository = expenseRepository;
        this.objectMapper = objectMapper;
    }

    public ExpenseAnalyticsResponse getAnalytics(String userId) {
        String categorySql = """
                SELECT category,
                       COUNT(*) AS tx_count,
                       COALESCE(SUM(COALESCE(personal_share, amount)), 0) AS total_spent,
                       COALESCE(ROUND(AVG(COALESCE(personal_share, amount)), 2), 0) AS avg_spent,
                       CASE
                           WHEN SUM(SUM(COALESCE(personal_share, amount))) OVER () = 0 THEN 0
                           ELSE ROUND(
                               (SUM(COALESCE(personal_share, amount)) * 100.0)
                               / SUM(SUM(COALESCE(personal_share, amount))) OVER (),
                               2
                           )
                       END AS share_percent
                FROM expenses
                WHERE user_id = ?
                GROUP BY category
                ORDER BY total_spent DESC
                """;

        List<ExpenseAnalyticsResponse.CategorySummary> byCategory = jdbcTemplate.query(
                categorySql,
                (rs, rowNum) -> new ExpenseAnalyticsResponse.CategorySummary(
                        rs.getString("category"),
                        rs.getLong("tx_count"),
                        rs.getBigDecimal("total_spent"),
                        rs.getBigDecimal("avg_spent"),
                        rs.getBigDecimal("share_percent")
                ),
                userId
        );

        String trendSql = """
                SELECT day, tx_count, daily_spent, cumulative_spent
                FROM (
                    SELECT TO_CHAR(DATE_TRUNC('day', created_at AT TIME ZONE 'UTC'), 'YYYY-MM-DD') AS day,
                           COUNT(*) AS tx_count,
                           COALESCE(SUM(COALESCE(personal_share, amount)), 0) AS daily_spent,
                           COALESCE(
                               SUM(SUM(COALESCE(personal_share, amount))) OVER (
                                   ORDER BY DATE_TRUNC('day', created_at AT TIME ZONE 'UTC')
                                   ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                               ),
                               0
                           ) AS cumulative_spent
                    FROM expenses
                    WHERE user_id = ?
                    GROUP BY DATE_TRUNC('day', created_at AT TIME ZONE 'UTC')
                ) t
                ORDER BY day DESC
                LIMIT 30
                """;

        List<ExpenseAnalyticsResponse.DailyTrend> dailyTrend = jdbcTemplate.query(
                trendSql,
                (rs, rowNum) -> new ExpenseAnalyticsResponse.DailyTrend(
                        rs.getString("day"),
                        rs.getLong("tx_count"),
                        rs.getBigDecimal("daily_spent"),
                        rs.getBigDecimal("cumulative_spent")
                ),
                userId
        );

        long totalTransactions = byCategory.stream()
                .mapToLong(ExpenseAnalyticsResponse.CategorySummary::txCount)
                .sum();
        BigDecimal totalPersonalSpent = byCategory.stream()
                .map(ExpenseAnalyticsResponse.CategorySummary::totalSpent)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        return new ExpenseAnalyticsResponse(userId, totalTransactions, totalPersonalSpent, byCategory, dailyTrend);
    }

    public byte[] exportProtobuf(String userId) {
        List<Expense> expenses = expenseRepository.findTop1000ByUserIdOrderByCreatedAtDesc(userId);
        return ExpenseProtoCodec.encodeBatch(toProtoBatch(userId, expenses));
    }

    public EncodingBenchmarkResponse benchmarkEncoding(String userId) {
        List<Expense> expenses = expenseRepository.findTop1000ByUserIdOrderByCreatedAtDesc(userId);
        List<ExpenseResponse> jsonItems = expenses.stream().map(this::toResponse).toList();
        ExpenseProtoCodec.ExpenseProtoBatch protoBatch = toProtoBatch(userId, expenses);

        long jsonStart = System.nanoTime();
        byte[] jsonBytes;
        try {
            jsonBytes = objectMapper.writeValueAsBytes(jsonItems);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize JSON benchmark payload", e);
        }
        long jsonElapsedNs = System.nanoTime() - jsonStart;

        long protoStart = System.nanoTime();
        byte[] protoBytes = ExpenseProtoCodec.encodeBatch(protoBatch);
        long protoElapsedNs = System.nanoTime() - protoStart;

        ExpenseProtoCodec.decodeBatch(protoBytes);

        double ratio = jsonBytes.length > 0
                ? round(((1.0 - ((double) protoBytes.length / jsonBytes.length)) * 100.0), 2)
                : 0.0;

        return new EncodingBenchmarkResponse(
                expenses.size(),
                jsonBytes.length,
                protoBytes.length,
                ratio,
                round(jsonElapsedNs / 1_000_000.0, 3),
                round(protoElapsedNs / 1_000_000.0, 3)
        );
    }

    private ExpenseProtoCodec.ExpenseProtoBatch toProtoBatch(String userId, List<Expense> expenses) {
        List<ExpenseProtoCodec.ExpenseProtoItem> items = expenses.stream()
                .map(e -> new ExpenseProtoCodec.ExpenseProtoItem(
                        1,
                        e.getId() != null ? e.getId() : 0L,
                        e.getUserId(),
                        e.getAmount() != null ? e.getAmount().toPlainString() : "0",
                        e.getCurrency(),
                        e.getCategory(),
                        e.getMerchant(),
                        e.getDescription(),
                        e.getPersonalShare() != null ? e.getPersonalShare().toPlainString() : "0",
                        e.getCreatedAt() != null ? e.getCreatedAt().toEpochMilli() : 0L
                ))
                .toList();
        return new ExpenseProtoCodec.ExpenseProtoBatch(1, userId, items);
    }

    private ExpenseResponse toResponse(Expense entity) {
        BigDecimal share = entity.getPersonalShare() != null ? entity.getPersonalShare() : entity.getAmount();
        List<String> sharedWith = (entity.getSharedWithCsv() == null || entity.getSharedWithCsv().isBlank())
                ? List.of()
                : Arrays.stream(entity.getSharedWithCsv().split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();
        return new ExpenseResponse(
                entity.getId(),
                entity.getUserId(),
                entity.getAmount(),
                entity.getCurrency(),
                entity.getCategory(),
                entity.getMerchant(),
                entity.getDescription(),
                sharedWith,
                share,
                entity.getDebtorShares(),
                "DB",
                entity.getCreatedAt()
        );
    }

    private double round(double value, int scale) {
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP).doubleValue();
    }
}
