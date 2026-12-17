package com.spendlens.debt.repository;

import com.spendlens.debt.entity.SharedDebt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SharedDebtRepository extends JpaRepository<SharedDebt, Long> {

    Optional<SharedDebt> findByUserIdAndFriendNameIgnoreCase(String userId, String friendName);

    List<SharedDebt> findByUserId(String userId);
}
