package com.spendlens.expense.repository;

import com.spendlens.expense.entity.IdempotencyKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, String> {

    @Modifying
    @Query(
            value = "INSERT INTO idempotency_keys (idempotency_key, user_id, response_body, created_at) VALUES (:key, :userId, :body, :createdAt) ON CONFLICT (idempotency_key) DO NOTHING",
            nativeQuery = true
    )
    int insertIfAbsent(
            @Param("key") String key,
            @Param("userId") String userId,
            @Param("body") String body,
            @Param("createdAt") Instant createdAt
    );

    @Modifying
    @Query(
            value = "UPDATE idempotency_keys SET response_body = :body WHERE idempotency_key = :key",
            nativeQuery = true
    )
    int updateResponseBody(@Param("key") String key, @Param("body") String body);
}
