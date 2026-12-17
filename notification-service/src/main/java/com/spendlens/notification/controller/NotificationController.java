package com.spendlens.notification.controller;

import com.spendlens.notification.entity.Notification;
import com.spendlens.notification.service.NotificationDispatcherService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationDispatcherService dispatcherService;

    public NotificationController(NotificationDispatcherService dispatcherService) {
        this.dispatcherService = dispatcherService;
    }

    @GetMapping
    public List<Notification> getAll() {
        return dispatcherService.findAll();
    }

    @GetMapping("/{userId}")
    public List<Notification> getByUser(@PathVariable String userId) {
        return dispatcherService.findByUserId(userId);
    }
}
