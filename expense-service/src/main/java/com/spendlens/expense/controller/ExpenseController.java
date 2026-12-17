package com.spendlens.expense.controller;

import com.spendlens.expense.dto.CreateExpenseRequest;
import com.spendlens.expense.dto.ExpenseResponse;
import com.spendlens.expense.dto.SmartInputRequest;
import com.spendlens.expense.dto.SmartInputResponse;
import com.spendlens.expense.service.ExpenseAppService;
import com.spendlens.expense.service.SmartInputRouterService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/v1/expenses")
public class ExpenseController {

    private final ExpenseAppService expenseAppService;
    private final SmartInputRouterService smartInputRouterService;

    public ExpenseController(ExpenseAppService expenseAppService, SmartInputRouterService smartInputRouterService) {
        this.expenseAppService = expenseAppService;
        this.smartInputRouterService = smartInputRouterService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseResponse create(@RequestBody CreateExpenseRequest request) {
        return expenseAppService.recordExpense(request);
    }

    @PostMapping("/input")
    public SmartInputResponse smartInput(@RequestBody SmartInputRequest request) {
        return smartInputRouterService.handle(request.userId(), request.rawText());
    }

    @GetMapping
    public List<ExpenseResponse> getAll() {
        return expenseAppService.findAll();
    }

    @GetMapping("/{userId}")
    public List<ExpenseResponse> getByUser(@PathVariable String userId) {
        return expenseAppService.findByUserId(userId);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        if (!expenseAppService.deleteById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Expense not found: " + id);
        }
    }
}
