package com.spendlens.budget.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "spending_stats", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"userId", "category", "yearMonth"})
})
public class SpendingStat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, length = 32)
    private String category;

    @Column(nullable = false, length = 7)
    private String yearMonth;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal totalPersonalSpent;

    @Column(nullable = false)
    private int txCount;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal averageTxAmount;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal projectedMonthlySpend;

    @Column(nullable = false)
    private int estimatedDaysLeft;

    @Column(nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private Long version = 0L;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getYearMonth() {
        return yearMonth;
    }

    public void setYearMonth(String yearMonth) {
        this.yearMonth = yearMonth;
    }

    public BigDecimal getTotalPersonalSpent() {
        return totalPersonalSpent;
    }

    public void setTotalPersonalSpent(BigDecimal totalPersonalSpent) {
        this.totalPersonalSpent = totalPersonalSpent;
    }

    public int getTxCount() {
        return txCount;
    }

    public void setTxCount(int txCount) {
        this.txCount = txCount;
    }

    public BigDecimal getAverageTxAmount() {
        return averageTxAmount;
    }

    public void setAverageTxAmount(BigDecimal averageTxAmount) {
        this.averageTxAmount = averageTxAmount;
    }

    public BigDecimal getProjectedMonthlySpend() {
        return projectedMonthlySpend;
    }

    public void setProjectedMonthlySpend(BigDecimal projectedMonthlySpend) {
        this.projectedMonthlySpend = projectedMonthlySpend;
    }

    public int getEstimatedDaysLeft() {
        return estimatedDaysLeft;
    }

    public void setEstimatedDaysLeft(int estimatedDaysLeft) {
        this.estimatedDaysLeft = estimatedDaysLeft;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }
}
