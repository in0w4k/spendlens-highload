package com.spendlens.debt.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.spendlens.debt.dto.CreateDebtRequest;
import com.spendlens.debt.dto.CreateRepaymentRequest;
import com.spendlens.debt.dto.UpdateDebtRequest;
import com.spendlens.debt.entity.Repayment;
import com.spendlens.debt.entity.SharedDebt;
import com.spendlens.debt.repository.ProcessedEventRepository;
import com.spendlens.debt.repository.RepaymentRepository;
import com.spendlens.debt.repository.SharedDebtRepository;
import com.spendlens.events.DebtUpdatedEvent;
import com.spendlens.events.ExpenseDeletedEvent;
import com.spendlens.events.ExpenseRecordedEvent;
import com.spendlens.events.KafkaTopics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class DebtAppService {

    private static final Logger log = LoggerFactory.getLogger(DebtAppService.class);

    private final SharedDebtRepository debtRepository;
    private final RepaymentRepository repaymentRepository;
    private final ProcessedEventRepository processedEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public DebtAppService(
            SharedDebtRepository debtRepository,
            RepaymentRepository repaymentRepository,
            ProcessedEventRepository processedEventRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper
    ) {
        this.debtRepository = debtRepository;
        this.repaymentRepository = repaymentRepository;
        this.processedEventRepository = processedEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = KafkaTopics.EXPENSES, groupId = "debt-group")
    @Transactional
    public void onExpenseRecorded(String payload) {
        JsonNode root = readPayload(payload);

        String eventType = root.path("eventType").asText("ExpenseRecorded");
        if ("ExpenseDeleted".equals(eventType)) {
            handleExpenseDeleted(convert(root, ExpenseDeletedEvent.class));
            return;
        }

        ExpenseRecordedEvent event = convert(root, ExpenseRecordedEvent.class);
        if (event.eventId() == null || event.eventId().isBlank() || event.userId() == null || event.amount() == null) {
            throw new IllegalArgumentException("ExpenseRecorded event is missing eventId, userId or amount");
        }

        if (processedEventRepository.insertIfAbsent(event.eventId(), Instant.now()) == 0) {
            log.debug("Skipping duplicate eventId={}", event.eventId());
            return;
        }

        Map<String, BigDecimal> sharesToApply = new java.util.LinkedHashMap<>();
        if (event.debtorShares() != null && !event.debtorShares().isEmpty()) {
            event.debtorShares().forEach((name, share) -> {
                if (name != null && !name.isBlank() && share != null && share.compareTo(BigDecimal.ZERO) > 0) {
                    sharesToApply.put(name.trim(), share);
                }
            });
        } else if (event.sharedWith() != null && !event.sharedWith().isEmpty()) {
            int participants = 1 + event.sharedWith().size();
            BigDecimal friendShare = event.amount()
                    .divide(BigDecimal.valueOf(participants), 2, RoundingMode.HALF_UP);
            for (String rawFriend : event.sharedWith()) {
                if (rawFriend != null && !rawFriend.isBlank()) {
                    sharesToApply.put(rawFriend.trim(), friendShare);
                }
            }
        }

        if (sharesToApply.isEmpty()) {
            return;
        }

        for (Map.Entry<String, BigDecimal> entry : sharesToApply.entrySet()) {
            String friendName = entry.getKey();
            BigDecimal friendShare = entry.getValue();
            SharedDebt debt = debtRepository.findForUpdate(event.userId(), friendName)
                    .orElseGet(() -> createNewDebt(event.userId(), friendName, event.currency()));

            debt.setTotalOwed(debt.getTotalOwed().add(friendShare));
            debt.setRemainingBalance(debt.getRemainingBalance().add(friendShare));
            debt.setStatus("OWED");
            debt.setUpdatedAt(Instant.now());
            debtRepository.save(debt);

            String curr = formatCurr(debt.getCurrency());
            String msg = String.format("%s должен +%s %s (%s). Всего: %s %s",
                    debt.getFriendName(), friendShare, curr,
                    event.merchant(), debt.getRemainingBalance(), curr);

            publishDebtUpdated(new DebtUpdatedEvent(
                    UUID.randomUUID().toString(),
                    "DebtUpdated",
                    debt.getUserId(),
                    debt.getFriendName(),
                    friendShare,
                    debt.getRemainingBalance(),
                    debt.getCurrency(),
                    debt.getStatus(),
                    msg,
                    Instant.now()
            ));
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

        if (event.debtorShares() == null || event.debtorShares().isEmpty()) {
            return;
        }

        for (Map.Entry<String, BigDecimal> entry : event.debtorShares().entrySet()) {
            String friendName = entry.getKey();
            BigDecimal share = entry.getValue();
            if (friendName == null || friendName.isBlank() || share == null || share.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            debtRepository.findForUpdate(event.userId(), friendName.trim())
                    .ifPresent(debt -> {
                        BigDecimal newTotalOwed = debt.getTotalOwed().subtract(share).max(BigDecimal.ZERO);
                        BigDecimal newRemaining = debt.getRemainingBalance().subtract(share).max(BigDecimal.ZERO);
                        if (newTotalOwed.compareTo(BigDecimal.ZERO) == 0 && newRemaining.compareTo(BigDecimal.ZERO) == 0) {
                            debtRepository.delete(debt);
                            log.info("Saga rollback removed debt userId={} friend={}", event.userId(), debt.getFriendName());
                        } else {
                            debt.setTotalOwed(newTotalOwed);
                            debt.setRemainingBalance(newRemaining);
                            if (newRemaining.compareTo(BigDecimal.ZERO) == 0) {
                                debt.setStatus("SETTLED");
                            } else if (debt.getTotalRepaid().compareTo(BigDecimal.ZERO) > 0) {
                                debt.setStatus("PARTIALLY_PAID");
                            } else {
                                debt.setStatus("OWED");
                            }
                            debt.setUpdatedAt(Instant.now());
                            debtRepository.save(debt);
                            log.info("Saga rollback reduced debt userId={} friend={} remaining={}",
                                    event.userId(), debt.getFriendName(), newRemaining);
                        }
                    });
        }
    }

    @Transactional
    public SharedDebt createManualDebt(CreateDebtRequest request) {
        String userId = (request.userId() == null || request.userId().isBlank()) ? "demo-user" : request.userId().trim();
        if (request.friendName() == null || request.friendName().isBlank()) {
            throw new IllegalArgumentException("friendName is required");
        }
        if (request.amount() == null || request.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Positive debt amount is required");
        }

        String friendName = request.friendName().trim();
        BigDecimal amount = request.amount().setScale(2, RoundingMode.HALF_UP);
        SharedDebt debt = debtRepository.findForUpdate(userId, friendName)
                .orElseGet(() -> createNewDebt(userId, friendName, request.currency()));

        debt.setTotalOwed(debt.getTotalOwed().add(amount));
        debt.setRemainingBalance(debt.getRemainingBalance().add(amount));
        debt.setStatus("OWED");
        debt.setUpdatedAt(Instant.now());
        SharedDebt saved = debtRepository.save(debt);

        String curr = formatCurr(saved.getCurrency());
        String msg = String.format("%s должен +%s %s. Итого: %s %s",
                saved.getFriendName(), amount, curr, saved.getRemainingBalance(), curr);

        publishDebtUpdated(new DebtUpdatedEvent(
                UUID.randomUUID().toString(),
                "DebtUpdated",
                saved.getUserId(),
                saved.getFriendName(),
                amount,
                saved.getRemainingBalance(),
                saved.getCurrency(),
                saved.getStatus(),
                msg,
                Instant.now()
        ));
        return saved;
    }

    @Transactional
    public SharedDebt recordRepayment(CreateRepaymentRequest request) {
        String userId = (request.userId() == null || request.userId().isBlank()) ? "demo-user" : request.userId().trim();
        if (request.friendName() == null || request.friendName().isBlank()) {
            throw new IllegalArgumentException("friendName is required");
        }
        if (request.amount() != null && request.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Positive repayment amount is required");
        }

        String friendName = request.friendName().trim();
        SharedDebt debt = findMatchingDebt(userId, friendName);

        BigDecimal repayAmount = request.amount() != null
                ? request.amount().setScale(2, RoundingMode.HALF_UP)
                : debt.getRemainingBalance();
        if (repayAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Debt for " + debt.getFriendName() + " is already settled");
        }

        Repayment repayment = new Repayment();
        repayment.setUserId(userId);
        repayment.setFriendName(debt.getFriendName());
        repayment.setAmount(repayAmount);
        repayment.setCurrency(debt.getCurrency());
        repayment.setNote(request.note());
        repayment.setRepaidAt(Instant.now());
        repaymentRepository.save(repayment);

        debt.setTotalRepaid(debt.getTotalRepaid().add(repayAmount));
        BigDecimal nextBalance = debt.getRemainingBalance().subtract(repayAmount);
        if (nextBalance.compareTo(BigDecimal.ZERO) <= 0) {
            debt.setRemainingBalance(BigDecimal.ZERO);
            debt.setStatus("SETTLED");
        } else {
            debt.setRemainingBalance(nextBalance);
            debt.setStatus("PARTIALLY_PAID");
        }
        debt.setUpdatedAt(Instant.now());
        SharedDebt saved = debtRepository.save(debt);

        String curr = formatCurr(saved.getCurrency());
        String msg = "SETTLED".equals(saved.getStatus())
                ? String.format("%s вернул %s %s. Долг погашен", saved.getFriendName(), repayAmount, curr)
                : String.format("%s вернул %s %s. Остаток: %s %s",
                        saved.getFriendName(), repayAmount, curr, saved.getRemainingBalance(), curr);

        publishDebtUpdated(new DebtUpdatedEvent(
                UUID.randomUUID().toString(),
                "DebtUpdated",
                saved.getUserId(),
                saved.getFriendName(),
                repayAmount.negate(),
                saved.getRemainingBalance(),
                saved.getCurrency(),
                saved.getStatus(),
                msg,
                Instant.now()
        ));

        return saved;
    }

    @Transactional
    public SharedDebt updateDebt(Long id, UpdateDebtRequest request) {
        SharedDebt debt = debtRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new IllegalArgumentException("Debt not found: " + id));

        if (request.friendName() != null && !request.friendName().isBlank()) {
            debt.setFriendName(request.friendName().trim());
        }

        BigDecimal delta = BigDecimal.ZERO;
        if (request.remainingBalance() != null) {
            if (request.remainingBalance().compareTo(BigDecimal.ZERO) < 0) {
                throw new IllegalArgumentException("Remaining balance cannot be negative");
            }
            BigDecimal oldRemaining = debt.getRemainingBalance();
            BigDecimal newRemaining = request.remainingBalance().setScale(2, RoundingMode.HALF_UP);
            delta = newRemaining.subtract(oldRemaining);

            debt.setRemainingBalance(newRemaining);
            if (newRemaining.compareTo(debt.getTotalOwed()) > 0) {
                debt.setTotalOwed(newRemaining);
                debt.setTotalRepaid(BigDecimal.ZERO);
            } else {
                debt.setTotalRepaid(debt.getTotalOwed().subtract(newRemaining));
            }

            if (newRemaining.compareTo(BigDecimal.ZERO) == 0) {
                debt.setStatus("SETTLED");
            } else if (debt.getTotalRepaid().compareTo(BigDecimal.ZERO) > 0) {
                debt.setStatus("PARTIALLY_PAID");
            } else {
                debt.setStatus("OWED");
            }
        }

        debt.setUpdatedAt(Instant.now());
        SharedDebt saved = debtRepository.save(debt);

        String curr = formatCurr(saved.getCurrency());
        String msg = String.format("Долг обновлён: %s · остаток %s %s",
                saved.getFriendName(), saved.getRemainingBalance(), curr);
        publishDebtUpdated(new DebtUpdatedEvent(
                UUID.randomUUID().toString(),
                "DebtUpdated",
                saved.getUserId(),
                saved.getFriendName(),
                delta,
                saved.getRemainingBalance(),
                saved.getCurrency(),
                saved.getStatus(),
                msg,
                Instant.now()
        ));
        return saved;
    }

    @Transactional
    public boolean deleteDebt(Long id) {
        if (!debtRepository.existsById(id)) {
            return false;
        }
        debtRepository.deleteById(id);
        log.info("Deleted debt id={}", id);
        return true;
    }

    private SharedDebt findMatchingDebt(String userId, String friendName) {
        return debtRepository.findForUpdate(userId, friendName)
                .orElseGet(() -> {
                    String query = friendName.toLowerCase(Locale.ROOT);
                    List<SharedDebt> userDebts = debtRepository.findByUserId(userId);
                    Long matchedId = userDebts.stream()
                            .filter(d -> d.getRemainingBalance().compareTo(BigDecimal.ZERO) > 0)
                            .filter(d -> matchesName(d.getFriendName(), query))
                            .findFirst()
                            .or(() -> userDebts.stream()
                                    .filter(d -> matchesName(d.getFriendName(), query))
                                    .findFirst())
                            .map(SharedDebt::getId)
                            .orElseThrow(() -> new IllegalArgumentException("No debt found for friend: " + friendName));
                    return debtRepository.findByIdForUpdate(matchedId)
                            .orElseThrow(() -> new IllegalArgumentException("No debt found for friend: " + friendName));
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

    private boolean matchesName(String storedName, String queryLower) {
        if (storedName == null) {
            return false;
        }
        String lower = storedName.toLowerCase(Locale.ROOT);
        return lower.equals(queryLower) || lower.contains(queryLower) || queryLower.contains(lower);
    }

    private String formatCurr(String currency) {
        return (currency == null || currency.isBlank() || "KZT".equalsIgnoreCase(currency)) ? "₸" : currency;
    }

    private SharedDebt createNewDebt(String userId, String friendName, String currency) {
        SharedDebt debt = new SharedDebt();
        debt.setUserId(userId);
        debt.setFriendName(friendName);
        debt.setTotalOwed(BigDecimal.ZERO);
        debt.setTotalRepaid(BigDecimal.ZERO);
        debt.setRemainingBalance(BigDecimal.ZERO);
        debt.setCurrency(currency == null || currency.isBlank() ? "KZT" : currency);
        debt.setStatus("OWED");
        debt.setUpdatedAt(Instant.now());
        return debt;
    }

    private void publishDebtUpdated(DebtUpdatedEvent outEvent) {
        try {
            String json = objectMapper.writeValueAsString(outEvent);
            kafkaTemplate.send(KafkaTopics.REMINDERS, outEvent.userId(), json);
            log.info("Published DebtUpdated friend={} status={} remaining={}",
                    outEvent.friendName(), outEvent.status(), outEvent.remainingBalance());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize DebtUpdatedEvent", ex);
        }
    }

    public List<SharedDebt> findAllDebts() {
        return debtRepository.findAll();
    }

    public List<SharedDebt> findDebtsByUser(String userId) {
        return debtRepository.findByUserId(userId);
    }

    public List<Repayment> findRepaymentsByUser(String userId) {
        return repaymentRepository.findByUserIdOrderByRepaidAtDesc(userId);
    }
}
