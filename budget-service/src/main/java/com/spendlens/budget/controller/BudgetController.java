package com.spendlens.budget.controller;

import com.spendlens.budget.dto.UpdateBudgetRequest;
import com.spendlens.budget.entity.Budget;
import com.spendlens.budget.entity.SpendingStat;
import com.spendlens.budget.service.BudgetAnalyzerService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/budgets")
public class BudgetController {

    private final BudgetAnalyzerService budgetService;
    private final String instanceId;

    public BudgetController(
            BudgetAnalyzerService budgetService,
            @Value("${spendlens.instance-id:budget-1}") String instanceId
    ) {
        this.budgetService = budgetService;
        this.instanceId = instanceId;
    }

    @GetMapping("/{userId}")
    public ResponseEntity<List<Budget>> getBudgets(@PathVariable String userId) {
        return ResponseEntity.ok()
                .header("X-Instance-Id", instanceId)
                .body(budgetService.getBudgets(userId));
    }

    @PutMapping
    public Budget upsertBudget(@RequestBody UpdateBudgetRequest request) {
        return budgetService.upsertBudget(request);
    }

    @GetMapping("/{userId}/stats")
    public ResponseEntity<List<SpendingStat>> getStats(@PathVariable String userId) {
        BudgetAnalyzerService.CachedStats cached = budgetService.getStatsWithCache(userId);
        return ResponseEntity.ok()
                .header("X-Cache", cached.cacheHit() ? "HIT" : "MISS")
                .header("X-Instance-Id", instanceId)
                .body(cached.stats());
    }
}
