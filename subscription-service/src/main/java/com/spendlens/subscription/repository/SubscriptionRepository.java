package com.spendlens.subscription.repository;

import com.spendlens.subscription.entity.Subscription;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {

    Optional<Subscription> findByUserIdAndMerchant(String userId, String merchant);

    List<Subscription> findByUserId(String userId);
}
