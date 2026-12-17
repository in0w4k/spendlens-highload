package com.spendlens.budget.repository;

import com.spendlens.budget.entity.Budget;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BudgetRepository extends JpaRepository<Budget, Long> {

    Optional<Budget> findByUserIdAndCategory(String userId, String category);

    List<Budget> findByUserId(String userId);
}
