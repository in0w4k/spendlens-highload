package com.spendlens.notification.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.spendlens.events.BudgetRiskDetectedEvent;
import com.spendlens.events.DebtUpdatedEvent;
import com.spendlens.events.KafkaTopics;
import com.spendlens.events.SubscriptionDetectedEvent;
import com.spendlens.notification.entity.Notification;
import com.spendlens.notification.repository.NotificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
public class NotificationDispatcherService {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcherService.class);

    private final NotificationRepository notificationRepository;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final String botToken;
    private final String defaultChatId;

    public NotificationDispatcherService(
            NotificationRepository notificationRepository,
            ObjectMapper objectMapper,
            @Value("${spendlens.telegram.bot-token:}") String botToken,
            @Value("${spendlens.telegram.chat-id:}") String defaultChatId
    ) {
        this.notificationRepository = notificationRepository;
        this.objectMapper = objectMapper;

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(5));
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();

        this.botToken = botToken == null ? "" : botToken.trim();
        this.defaultChatId = defaultChatId == null ? "" : defaultChatId.trim();
        log.info("NotificationDispatcherService Telegram push: {} (defaultChatId={})",
                this.botToken.isBlank() ? "DISABLED" : "ENABLED",
                this.defaultChatId.isBlank() ? "NOT_SET" : "SET");
    }

    @KafkaListener(topics = {KafkaTopics.BUDGET_ALERTS, KafkaTopics.REMINDERS}, groupId = "notification-group")
    @Transactional
    public void onAlertOrReminder(String payload, @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        JsonNode root = readPayload(payload, topic);
        String eventId = root.path("eventId").asText("");
        String eventType = root.path("eventType").asText("");
        if (eventId.isBlank() || eventType.isBlank()) {
            throw new IllegalArgumentException("Event on topic " + topic + " is missing eventId or eventType");
        }
        if (notificationRepository.existsByEventId(eventId)) {
            log.debug("Duplicate notification skipped eventId={}", eventId);
            return;
        }

        String userId;
        String title;
        String message;
        boolean pushTelegram = true;

        switch (eventType) {
            case "BudgetRiskDetected" -> {
                BudgetRiskDetectedEvent ev = convert(root, BudgetRiskDetectedEvent.class);
                userId = ev.userId();
                title = "Бюджет · " + categoryRu(ev.category());
                message = ev.message();
            }
            case "SubscriptionDetected" -> {
                SubscriptionDetectedEvent ev = convert(root, SubscriptionDetectedEvent.class);
                userId = ev.userId();
                title = "Подписка · " + ev.merchant();
                message = ev.message();
            }
            case "DebtUpdated" -> {
                DebtUpdatedEvent ev = convert(root, DebtUpdatedEvent.class);
                userId = ev.userId();
                title = "SETTLED".equalsIgnoreCase(ev.status())
                        ? "Долг погашен · " + ev.friendName()
                        : "Долг · " + ev.friendName();
                message = ev.message();
                if (message != null && message.startsWith("Долг обновлён:")) {
                    pushTelegram = false;
                }
            }
            default -> {
                log.warn("Unknown eventType={} on topic={}", eventType, topic);
                return;
            }
        }

        String deliveryStatus = pushTelegram
                ? sendTelegramIfConfigured(userId, title, message)
                : "LOGGED_LOCAL";

        Notification notification = new Notification();
        notification.setEventId(eventId);
        notification.setUserId(userId);
        notification.setEventType(eventType);
        notification.setTopic(topic);
        notification.setTitle(title);
        notification.setMessage(message);
        notification.setDeliveryStatus(deliveryStatus);
        notification.setCreatedAt(Instant.now());
        notificationRepository.save(notification);

        log.info("Saved notification eventType={} topic={} status={} title=\"{}\"",
                eventType, topic, deliveryStatus, title);
    }

    private JsonNode readPayload(String payload, String topic) {
        if (payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("Empty event payload on topic " + topic);
        }
        try {
            return objectMapper.readTree(payload);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid event JSON on topic " + topic + ": " + ex.getMessage(), ex);
        }
    }

    private <T> T convert(JsonNode root, Class<T> type) {
        try {
            return objectMapper.treeToValue(root, type);
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot deserialize " + type.getSimpleName() + ": " + ex.getMessage(), ex);
        }
    }

    private String sendTelegramIfConfigured(String userId, String title, String message) {
        if (botToken.isBlank()) {
            return "LOGGED_LOCAL";
        }
        String targetChatId = resolveChatId(userId);
        if (targetChatId.isBlank()) {
            return "LOGGED_LOCAL";
        }
        try {
            String url = "https://api.telegram.org/bot" + botToken + "/sendMessage";
            String text = title + "\n" + message;
            restClient.post()
                    .uri(URI.create(url))
                    .body(Map.of("chat_id", targetChatId, "text", text))
                    .retrieve()
                    .toBodilessEntity();
            return "SENT_TELEGRAM";
        } catch (Exception ex) {
            log.warn("Telegram delivery failed (logged locally): {}", ex.getMessage());
            return "TELEGRAM_FAILED_LOGGED";
        }
    }

    private String resolveChatId(String userId) {
        if (userId != null && userId.startsWith("tg-")) {
            return userId.substring(3);
        }
        return "";
    }

    private String categoryRu(String category) {
        if (category == null) {
            return "Другое";
        }
        return switch (category.toUpperCase()) {
            case "FOOD" -> "Еда";
            case "TRANSPORT" -> "Транспорт";
            case "SUBSCRIPTION" -> "Подписки";
            case "ENTERTAINMENT" -> "Развлечения";
            case "SHOPPING" -> "Покупки";
            default -> "Другое";
        };
    }

    public List<Notification> findAll() {
        return notificationRepository.findAllByOrderByCreatedAtDesc();
    }

    public List<Notification> findByUserId(String userId) {
        return notificationRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }
}
