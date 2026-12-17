package com.spendlens.debt.controller;

import com.spendlens.debt.dto.CreateDebtRequest;
import com.spendlens.debt.dto.CreateRepaymentRequest;
import com.spendlens.debt.dto.UpdateDebtRequest;
import com.spendlens.debt.entity.Repayment;
import com.spendlens.debt.entity.SharedDebt;
import com.spendlens.debt.service.DebtAppService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class DebtController {

    private final DebtAppService debtService;

    public DebtController(DebtAppService debtService) {
        this.debtService = debtService;
    }

    @GetMapping("/debts")
    public List<SharedDebt> getAllDebts() {
        return debtService.findAllDebts();
    }

    @GetMapping("/debts/{userId}")
    public List<SharedDebt> getDebtsByUser(@PathVariable String userId) {
        return debtService.findDebtsByUser(userId);
    }

    @PostMapping("/debts")
    @ResponseStatus(HttpStatus.CREATED)
    public SharedDebt createDebt(@RequestBody CreateDebtRequest request) {
        try {
            return debtService.createManualDebt(request);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PutMapping("/debts/{id}")
    public SharedDebt updateDebt(@PathVariable Long id, @RequestBody UpdateDebtRequest request) {
        try {
            return debtService.updateDebt(id, request);
        } catch (IllegalArgumentException ex) {
            HttpStatus status = ex.getMessage() != null && ex.getMessage().startsWith("Debt not found")
                    ? HttpStatus.NOT_FOUND
                    : HttpStatus.BAD_REQUEST;
            throw new ResponseStatusException(status, ex.getMessage(), ex);
        }
    }

    @DeleteMapping("/debts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDebt(@PathVariable Long id) {
        if (!debtService.deleteDebt(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Debt not found: " + id);
        }
    }

    @PostMapping("/repayments")
    @ResponseStatus(HttpStatus.CREATED)
    public SharedDebt createRepayment(@RequestBody CreateRepaymentRequest request) {
        try {
            return debtService.recordRepayment(request);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @GetMapping("/repayments/{userId}")
    public List<Repayment> getRepaymentsByUser(@PathVariable String userId) {
        return debtService.findRepaymentsByUser(userId);
    }
}
