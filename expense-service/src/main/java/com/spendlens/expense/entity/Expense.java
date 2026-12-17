package com.spendlens.expense.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "expenses")
public class Expense {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String userId;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 8)
    private String currency;

    @Column(nullable = false, length = 32)
    private String category;

    @Column(nullable = false, length = 128)
    private String merchant;

    @Column(nullable = false, length = 512)
    private String description;

    @Column(length = 512)
    private String rawText;

    @Column(length = 512)
    private String sharedWithCsv;

    @Column(precision = 14, scale = 2)
    private BigDecimal personalShare;

    @Column(length = 1024)
    private String debtorSharesJson;

    @Column(nullable = false)
    private Instant createdAt;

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

    public BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getMerchant() {
        return merchant;
    }

    public void setMerchant(String merchant) {
        this.merchant = merchant;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getRawText() {
        return rawText;
    }

    public void setRawText(String rawText) {
        this.rawText = rawText;
    }

    public String getSharedWithCsv() {
        return sharedWithCsv;
    }

    public void setSharedWithCsv(String sharedWithCsv) {
        this.sharedWithCsv = sharedWithCsv;
    }

    public BigDecimal getPersonalShare() {
        return personalShare;
    }

    public void setPersonalShare(BigDecimal personalShare) {
        this.personalShare = personalShare;
    }

    public String getDebtorSharesJson() {
        return debtorSharesJson;
    }

    public void setDebtorSharesJson(String debtorSharesJson) {
        this.debtorSharesJson = debtorSharesJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
