package com.spendlens.subscription.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.spendlens.events.ExpenseDeletedEvent;
import com.spendlens.events.ExpenseRecordedEvent;
import com.spendlens.events.KafkaTopics;
import com.spendlens.events.SubscriptionDetectedEvent;
import com.spendlens.subscription.dto.UpdateSubscriptionRequest;
import com.spendlens.subscription.entity.ExpenseOccurrence;
import com.spendlens.subscription.entity.Subscription;
import com.spendlens.subscription.repository.ExpenseOccurrenceRepository;
import com.spendlens.subscription.repository.ProcessedEventRepository;
import com.spendlens.subscription.repository.SubscriptionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class SubscriptionDetectorService {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionDetectorService.class);

    private static final Set<String> KNOWN_SUBSCRIPTION_MERCHANTS = Set.of(
            "spotify", "netflix", "youtube premium", "youtube", "yandex plus", "яндекс плюс",
            "яндекс музыка", "yandex music", "vk music", "discord", "discord nitro",
            "google one", "adobe", "duolingo", "ps plus", "xbox", "okko", "ivi", "megogo",
            "icloud", "chatgpt", "telegram premium", "apple music", "kinopoisk"
    );

    private final ExpenseOccurrenceRepository occurrenceRepository;
    private final SubscriptionRepository subscriptionRepository;
    private final ProcessedEventRepository processedEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public SubscriptionDetectorService(
            ExpenseOccurrenceRepository occurrenceRepository,
            SubscriptionRepository subscriptionRepository,
            ProcessedEventRepository processedEventRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper
    ) {
        this.occurrenceRepository = occurrenceRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.processedEventRepository = processedEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = KafkaTopics.EXPENSES, groupId = "subscription-group")
    @Transactional
    public void onExpenseRecorded(String payload) {
        JsonNode root = readPayload(payload);

        String eventType = root.path("eventType").asText("ExpenseRecorded");
        if ("ExpenseDeleted".equals(eventType)) {
            handleExpenseDeleted(convert(root, ExpenseDeletedEvent.class));
            return;
        }

        ExpenseRecordedEvent event = convert(root, ExpenseRecordedEvent.class);
        if (event.eventId() == null || event.eventId().isBlank() || event.userId() == null
                || event.amount() == null || event.merchant() == null) {
            throw new IllegalArgumentException("ExpenseRecorded event is missing eventId, userId, amount or merchant");
        }

        if (processedEventRepository.insertIfAbsent(event.eventId(), Instant.now()) == 0) {
            log.debug("Skipping duplicate eventId={}", event.eventId());
            return;
        }

        String normalizedMerchant = event.merchant().trim().toLowerCase(Locale.ROOT);

        ExpenseOccurrence occurrence = new ExpenseOccurrence();
        occurrence.setUserId(event.userId());
        occurrence.setMerchantNormalized(normalizedMerchant);
        occurrence.setAmount(event.amount());
        occurrence.setCurrency(event.currency());
        occurrence.setOccurredAt(event.occurredAt());
        occurrenceRepository.save(occurrence);

        List<ExpenseOccurrence> history = occurrenceRepository.findByUserIdAndMerchantNormalized(event.userId(), normalizedMerchant);
        long similarCount = history.stream()
                .filter(o -> isWithinTenPercent(o.getAmount(), event.amount()))
                .count();

        boolean isExplicitSubscription = "SUBSCRIPTION".equalsIgnoreCase(event.category())
                || KNOWN_SUBSCRIPTION_MERCHANTS.contains(normalizedMerchant);

        if (similarCount >= 2 || isExplicitSubscription) {
            LocalDate chargeDate = LocalDate.now(ZoneOffset.UTC);
            LocalDate nextChargeDate = (event.billingDay() != null && event.billingDay() >= 1 && event.billingDay() <= 31)
                    ? computeNextChargeDate(chargeDate, event.billingDay())
                    : chargeDate.plusDays(30);

            Subscription sub = subscriptionRepository.findByUserIdAndMerchant(event.userId(), event.merchant())
                    .orElseGet(() -> {
                        Subscription s = new Subscription();
                        s.setUserId(event.userId());
                        s.setMerchant(event.merchant());
                        s.setBillingCycleDays(30);
                        s.setStatus("ACTIVE");
                        return s;
                    });
            sub.setAmount(event.amount());
            sub.setCurrency(event.currency());
            sub.setOccurrencesCount((int) similarCount);
            sub.setLastChargedDate(chargeDate);
            sub.setNextChargeDate(nextChargeDate);
            sub.setStatus("ACTIVE");
            subscriptionRepository.save(sub);

            String curr = (event.currency() == null || event.currency().isBlank() || "KZT".equalsIgnoreCase(event.currency()))
                    ? "₸" : event.currency();
            String message = String.format(
                    "Подписка %s: %s %s/мес, следующее списание %s",
                    event.merchant(), event.amount(), curr, nextChargeDate
            );

            SubscriptionDetectedEvent outEvent = new SubscriptionDetectedEvent(
                    UUID.randomUUID().toString(),
                    "SubscriptionDetected",
                    event.userId(),
                    event.merchant(),
                    event.amount(),
                    event.currency(),
                    (int) similarCount,
                    nextChargeDate,
                    message,
                    Instant.now()
            );
            publishSubscriptionDetected(outEvent);
        }
    }

    private void handleExpenseDeleted(ExpenseDeletedEvent event) {
        if (event.eventId() == null || event.eventId().isBlank()) {
            throw new IllegalArgumentException("ExpenseDeleted event is missing eventId");
        }
        if (processedEventRepository.insertIfAbsent(event.eventId(), Instant.now()) == 0) {
            log.debug("Skipping duplicate deleted eventId={}", event.eventId());
            return;
        }

        if (event.merchant() == null || event.merchant().isBlank()) {
            return;
        }
        String normalizedMerchant = event.merchant().trim().toLowerCase(Locale.ROOT);
        List<ExpenseOccurrence> history = occurrenceRepository.findByUserIdAndMerchantNormalized(event.userId(), normalizedMerchant);
        if (history.isEmpty()) {
            return;
        }

        ExpenseOccurrence toDelete = history.stream()
                .filter(o -> event.amount() != null && o.getAmount().compareTo(event.amount()) == 0)
                .findFirst()
                .orElse(history.get(history.size() - 1));
        occurrenceRepository.delete(toDelete);

        int remainingCount = history.size() - 1;
        subscriptionRepository.findByUserIdAndMerchant(event.userId(), event.merchant())
                .ifPresent(sub -> {
                    if (remainingCount <= 0) {
                        subscriptionRepository.delete(sub);
                        log.info("Saga rollback removed subscription userId={} merchant={}", event.userId(), event.merchant());
                    } else {
                        sub.setOccurrencesCount(remainingCount);
                        subscriptionRepository.save(sub);
                        log.info("Saga rollback decremented subscription userId={} merchant={} occurrences={}",
                                event.userId(), event.merchant(), remainingCount);
                    }
                });
    }

    private JsonNode readPayload(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("Empty expense event payload");
        }
        try {
            return objectMapper.readTree(payload);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid expense event JSON: " + ex.getMessage(), ex);
        }
    }

    private <T> T convert(JsonNode root, Class<T> type) {
        try {
            return objectMapper.treeToValue(root, type);
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot deserialize " + type.getSimpleName() + ": " + ex.getMessage(), ex);
        }
    }

    private boolean isWithinTenPercent(BigDecimal a, BigDecimal b) {
        if (a.compareTo(BigDecimal.ZERO) <= 0 || b.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        BigDecimal diff = a.subtract(b).abs();
        BigDecimal threshold = b.multiply(new BigDecimal("0.10"));
        return diff.compareTo(threshold) <= 0;
    }

    private void publishSubscriptionDetected(SubscriptionDetectedEvent outEvent) {
        try {
            String json = objectMapper.writeValueAsString(outEvent);
            kafkaTemplate.send(KafkaTopics.REMINDERS, outEvent.userId(), json);
            log.info("Published SubscriptionDetected merchant={} occurrences={} userId={}",
                    outEvent.merchant(), outEvent.occurrencesCount(), outEvent.userId());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize SubscriptionDetectedEvent", ex);
        }
    }

    public List<Subscription> findAll() {
        return subscriptionRepository.findAll();
    }

    public List<Subscription> findByUserId(String userId) {
        return subscriptionRepository.findByUserId(userId);
    }

    @Transactional
    public Subscription updateSchedule(UpdateSubscriptionRequest request) {
        String userId = (request.userId() == null || request.userId().isBlank()) ? "demo-user" : request.userId().trim();
        if (request.merchant() == null || request.merchant().isBlank()) {
            throw new IllegalArgumentException("merchant is required");
        }
        String query = request.merchant().trim().toLowerCase(Locale.ROOT);
        Subscription sub = subscriptionRepository.findByUserId(userId).stream()
                .filter(s -> s.getMerchant().toLowerCase(Locale.ROOT).contains(query)
                        || query.contains(s.getMerchant().toLowerCase(Locale.ROOT)))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Subscription not found: " + request.merchant()));

        if (request.billingDay() != null && request.billingDay() >= 1 && request.billingDay() <= 31) {
            sub.setNextChargeDate(computeNextChargeDate(LocalDate.now(ZoneOffset.UTC), request.billingDay()));
        }
        if (request.amount() != null && request.amount().compareTo(BigDecimal.ZERO) > 0) {
            sub.setAmount(request.amount());
        }
        if (request.status() != null && !request.status().isBlank()) {
            sub.setStatus(request.status().trim().toUpperCase(Locale.ROOT));
        }
        return subscriptionRepository.save(sub);
    }

    private LocalDate computeNextChargeDate(LocalDate today, int billingDay) {
        LocalDate baseMonth = billingDay <= today.getDayOfMonth() ? today.plusMonths(1) : today;
        int clampedDay = Math.min(billingDay, baseMonth.lengthOfMonth());
        return baseMonth.withDayOfMonth(clampedDay);
    }

    @Transactional
    public boolean deleteById(Long id) {
        if (!subscriptionRepository.existsById(id)) {
            return false;
        }
        subscriptionRepository.deleteById(id);
        return true;
    }
}
