package com.spendlens.budget.controller;

import com.spendlens.budget.dto.UpdateBudgetRequest;
import com.spendlens.budget.entity.Budget;
import com.spendlens.budget.entity.SpendingStat;
import com.spendlens.budget.service.BudgetAnalyzerService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/budgets")
public class BudgetController {

    private final BudgetAnalyzerService budgetService;

    public BudgetController(BudgetAnalyzerService budgetService) {
        this.budgetService = budgetService;
    }

    @GetMapping("/{userId}")
    public List<Budget> getBudgets(@PathVariable String userId) {
        return budgetService.getBudgets(userId);
    }

    @PutMapping
    public Budget upsertBudget(@RequestBody UpdateBudgetRequest request) {
        return budgetService.upsertBudget(request);
    }

    @GetMapping("/{userId}/stats")
    public List<SpendingStat> getStats(@PathVariable String userId) {
        return budgetService.getStats(userId);
    }
}
