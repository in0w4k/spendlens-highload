package com.spendlens.debt.repository;

import com.spendlens.debt.entity.SharedDebt;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface SharedDebtRepository extends JpaRepository<SharedDebt, Long> {

    Optional<SharedDebt> findByUserIdAndFriendNameIgnoreCase(String userId, String friendName);

    List<SharedDebt> findByUserId(String userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM SharedDebt d WHERE d.userId = :userId AND LOWER(d.friendName) = LOWER(:friendName)")
    Optional<SharedDebt> findForUpdate(@Param("userId") String userId, @Param("friendName") String friendName);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM SharedDebt d WHERE d.id = :id")
    Optional<SharedDebt> findByIdForUpdate(@Param("id") Long id);
}
