package com.spendlens.subscription.repository;

import com.spendlens.subscription.entity.ExpenseOccurrence;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ExpenseOccurrenceRepository extends JpaRepository<ExpenseOccurrence, Long> {

    List<ExpenseOccurrence> findByUserIdAndMerchantNormalized(String userId, String merchantNormalized);
}
