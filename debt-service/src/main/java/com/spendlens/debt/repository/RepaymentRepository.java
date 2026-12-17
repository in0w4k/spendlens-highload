package com.spendlens.debt.repository;

import com.spendlens.debt.entity.Repayment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RepaymentRepository extends JpaRepository<Repayment, Long> {

    List<Repayment> findByUserIdOrderByRepaidAtDesc(String userId);
}
