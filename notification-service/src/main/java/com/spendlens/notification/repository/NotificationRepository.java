package com.spendlens.notification.repository;

import com.spendlens.notification.entity.Notification;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    boolean existsByEventId(String eventId);

    List<Notification> findByUserIdOrderByCreatedAtDesc(String userId);

    List<Notification> findAllByOrderByCreatedAtDesc();
}
