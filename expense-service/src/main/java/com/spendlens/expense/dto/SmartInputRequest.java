package com.spendlens.expense.dto;

public record SmartInputRequest(
        String userId,
        String rawText
) {
}
