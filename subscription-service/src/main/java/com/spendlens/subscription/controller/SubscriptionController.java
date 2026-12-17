package com.spendlens.subscription.controller;

import com.spendlens.subscription.dto.UpdateSubscriptionRequest;
import com.spendlens.subscription.entity.Subscription;
import com.spendlens.subscription.service.SubscriptionDetectorService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/v1/subscriptions")
public class SubscriptionController {

    private final SubscriptionDetectorService detectorService;

    public SubscriptionController(SubscriptionDetectorService detectorService) {
        this.detectorService = detectorService;
    }

    @GetMapping
    public List<Subscription> getAll() {
        return detectorService.findAll();
    }

    @GetMapping("/{userId}")
    public List<Subscription> getByUser(@PathVariable String userId) {
        return detectorService.findByUserId(userId);
    }

    @RequestMapping(path = "/schedule", method = {RequestMethod.PATCH, RequestMethod.PUT, RequestMethod.POST})
    public Subscription updateSchedule(@RequestBody UpdateSubscriptionRequest request) {
        return detectorService.updateSchedule(request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        if (!detectorService.deleteById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Subscription not found: " + id);
        }
    }
}
