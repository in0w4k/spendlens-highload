package com.spendlens.expense.dto;

public record SmartInputResponse(
        String intent,
        String message,
        ExpenseResponse expense
) {
}
