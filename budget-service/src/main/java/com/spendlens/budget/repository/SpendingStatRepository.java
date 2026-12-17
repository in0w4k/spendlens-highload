package com.spendlens.budget.repository;

import com.spendlens.budget.entity.SpendingStat;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SpendingStatRepository extends JpaRepository<SpendingStat, Long> {

    Optional<SpendingStat> findByUserIdAndCategoryAndYearMonth(String userId, String category, String yearMonth);

    List<SpendingStat> findByUserId(String userId);
}
