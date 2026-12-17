package com.spendlens.expense.repository;

import com.spendlens.expense.entity.Expense;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ExpenseRepository extends JpaRepository<Expense, Long> {

    List<Expense> findByUserIdOrderByCreatedAtDesc(String userId);
}
