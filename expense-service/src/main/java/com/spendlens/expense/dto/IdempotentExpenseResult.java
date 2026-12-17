package com.spendlens.expense.dto;

public record IdempotentExpenseResult(
        ExpenseResponse response,
        boolean replayed
) {
}
