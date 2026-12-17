package com.spendlens.expense.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.spendlens.events.ExpenseDeletedEvent;
import com.spendlens.events.ExpenseRecordedEvent;
import com.spendlens.events.KafkaTopics;
import com.spendlens.expense.dto.CreateExpenseRequest;
import com.spendlens.expense.dto.ExpenseResponse;
import com.spendlens.expense.dto.IdempotentExpenseResult;
import com.spendlens.expense.dto.ParsedInput;
import com.spendlens.expense.entity.Expense;
import com.spendlens.expense.entity.IdempotencyKey;
import com.spendlens.expense.entity.OutboxEvent;
import com.spendlens.expense.repository.ExpenseRepository;
import com.spendlens.expense.repository.IdempotencyKeyRepository;
import com.spendlens.expense.repository.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class ExpenseAppService {

    private static final Logger log = LoggerFactory.getLogger(ExpenseAppService.class);

    private final ExpenseRepository expenseRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final IdempotencyKeyRepository idempotencyKeyRepository;
    private final ExpenseTextParser textParser;
    private final GroqExpenseParser groqParser;
    private final ObjectMapper objectMapper;

    public ExpenseAppService(
            ExpenseRepository expenseRepository,
            OutboxEventRepository outboxEventRepository,
            IdempotencyKeyRepository idempotencyKeyRepository,
            ExpenseTextParser textParser,
            GroqExpenseParser groqParser,
            ObjectMapper objectMapper
    ) {
        this.expenseRepository = expenseRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.idempotencyKeyRepository = idempotencyKeyRepository;
        this.textParser = textParser;
        this.groqParser = groqParser;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public IdempotentExpenseResult recordExpenseIdempotent(CreateExpenseRequest request, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return new IdempotentExpenseResult(recordExpense(request), false);
        }

        String normalizedKey = idempotencyKey.trim();
        Optional<IdempotencyKey> existing = idempotencyKeyRepository.findById(normalizedKey);
        if (existing.isPresent() && existing.get().getResponseBody() != null && !existing.get().getResponseBody().isBlank()) {
            return new IdempotentExpenseResult(deserializeResponse(existing.get().getResponseBody()), true);
        }

        String userId = (request.userId() != null && !request.userId().isBlank())
                ? request.userId().trim()
                : "demo-user";
        int inserted = idempotencyKeyRepository.insertIfAbsent(normalizedKey, userId, "", Instant.now());
        if (inserted == 0) {
            IdempotencyKey replayed = idempotencyKeyRepository.findById(normalizedKey)
                    .orElseThrow(() -> new IllegalStateException("Idempotency key missing after conflict: " + normalizedKey));
            if (replayed.getResponseBody() == null || replayed.getResponseBody().isBlank()) {
                throw new IllegalStateException("Concurrent idempotent request still in progress");
            }
            return new IdempotentExpenseResult(deserializeResponse(replayed.getResponseBody()), true);
        }

        ExpenseResponse created = recordExpense(request);
        idempotencyKeyRepository.updateResponseBody(normalizedKey, serializeResponse(created));
        return new IdempotentExpenseResult(created, false);
    }

    @Transactional
    public ExpenseResponse recordExpense(CreateExpenseRequest request) {
        ParsedInput preParsed = null;
        if (request.rawText() != null && !request.rawText().isBlank()) {
            Optional<ParsedInput> groq = groqParser.tryParse(request.rawText());
            if (groq.isPresent()) {
                ParsedInput p = groq.get();
                if (!"EXPENSE".equals(p.intent())) {
                    throw new IllegalArgumentException(
                            p.replyHint() != null ? p.replyHint() : "Message is not an expense (intent=" + p.intent() + ")"
                    );
                }
                preParsed = p;
            } else {
                preParsed = fromRegex(textParser.parse(request.rawText()));
            }
        }
        return recordWithParsedInput(request, preParsed);
    }

    @Transactional
    public ExpenseResponse recordWithParsedInput(CreateExpenseRequest request, ParsedInput parsed) {
        BigDecimal amount = request.amount() != null
                ? request.amount()
                : (parsed != null ? parsed.amount() : null);
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Positive expense amount is required");
        }

        String userId = (request.userId() != null && !request.userId().isBlank())
                ? request.userId().trim()
                : "demo-user";
        String currency = nonBlankOr(request.currency(), parsed != null ? parsed.currency() : "KZT").toUpperCase();
        String category = nonBlankOr(request.category(), parsed != null ? parsed.category() : "OTHER").toUpperCase();
        String merchant = nonBlankOr(request.merchant(), parsed != null ? parsed.merchant() : "General");
        String description = nonBlankOr(request.description(), parsed != null ? parsed.description() : merchant);

        Map<String, BigDecimal> debtorShares = new LinkedHashMap<>();
        BigDecimal personalShare;

        if (request.sharedWith() != null && !request.sharedWith().isEmpty()) {
            int participants = 1 + request.sharedWith().size();
            BigDecimal each = amount.divide(BigDecimal.valueOf(participants), 2, RoundingMode.HALF_UP);
            personalShare = each;
            for (String friend : request.sharedWith()) {
                if (friend != null && !friend.isBlank()) {
                    debtorShares.put(friend.trim(), each);
                }
            }
        } else if (parsed != null) {
            if (parsed.debtorShares() != null) {
                debtorShares.putAll(parsed.debtorShares());
            }
            personalShare = (parsed.personalShare() != null && parsed.personalShare().compareTo(BigDecimal.ZERO) > 0)
                    ? parsed.personalShare()
                    : amount;
        } else {
            personalShare = amount;
        }

        if (!debtorShares.isEmpty()) {
            BigDecimal debtorsSum = debtorShares.values().stream()
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal expectedPersonal = amount.subtract(debtorsSum)
                    .max(BigDecimal.ZERO)
                    .setScale(2, RoundingMode.HALF_UP);
            if (personalShare == null
                    || personalShare.subtract(expectedPersonal).abs().compareTo(new BigDecimal("0.05")) > 0) {
                personalShare = expectedPersonal;
            }
        }

        List<String> sharedWith = List.copyOf(debtorShares.keySet());
        String parsedBy = parsed != null ? parsed.source() : "STRUCTURED";

        Expense entity = new Expense();
        entity.setUserId(userId);
        entity.setAmount(amount);
        entity.setCurrency(currency);
        entity.setCategory(category);
        entity.setMerchant(merchant);
        entity.setDescription(description);
        entity.setRawText(request.rawText());
        entity.setSharedWithCsv(sharedWith.isEmpty() ? "" : String.join(",", sharedWith));
        entity.setPersonalShare(personalShare);
        entity.setDebtorShares(debtorShares);
        entity.setCreatedAt(Instant.now());

        Expense saved = expenseRepository.save(entity);

        String eventId = UUID.randomUUID().toString();
        ExpenseRecordedEvent event = new ExpenseRecordedEvent(
                eventId,
                "ExpenseRecorded",
                saved.getId(),
                saved.getUserId(),
                saved.getAmount(),
                saved.getCurrency(),
                saved.getCategory(),
                saved.getMerchant(),
                saved.getDescription(),
                sharedWith,
                personalShare,
                debtorShares,
                parsed != null ? parsed.billingDay() : null,
                saved.getCreatedAt()
        );

        saveOutboxEvent(
                UUID.fromString(eventId),
                String.valueOf(saved.getId()),
                KafkaTopics.EXPENSES,
                saved.getUserId(),
                "ExpenseRecorded",
                event
        );

        return new ExpenseResponse(
                saved.getId(),
                saved.getUserId(),
                saved.getAmount(),
                saved.getCurrency(),
                saved.getCategory(),
                saved.getMerchant(),
                saved.getDescription(),
                sharedWith,
                personalShare,
                debtorShares,
                parsedBy,
                saved.getCreatedAt()
        );
    }

    public List<ExpenseResponse> findAll() {
        return expenseRepository.findAll().stream()
                .map(e -> toSimpleResponse(e, splitCsv(e.getSharedWithCsv())))
                .toList();
    }

    public List<ExpenseResponse> findByUserId(String userId) {
        return expenseRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(e -> toSimpleResponse(e, splitCsv(e.getSharedWithCsv())))
                .toList();
    }

    @Transactional
    public boolean deleteById(Long id) {
        Optional<Expense> found = expenseRepository.findById(id);
        if (found.isEmpty()) {
            return false;
        }
        Expense entity = found.get();
        Map<String, BigDecimal> debtorShares = entity.getDebtorShares() != null
                ? Map.copyOf(entity.getDebtorShares())
                : Map.of();
        BigDecimal personalShare = entity.getPersonalShare() != null ? entity.getPersonalShare() : entity.getAmount();
        expenseRepository.delete(entity);

        String eventId = UUID.randomUUID().toString();
        ExpenseDeletedEvent deletedEvent = new ExpenseDeletedEvent(
                eventId,
                "ExpenseDeleted",
                entity.getId(),
                entity.getUserId(),
                entity.getAmount(),
                entity.getCurrency(),
                entity.getCategory(),
                entity.getMerchant(),
                personalShare,
                debtorShares,
                Instant.now()
        );
        saveOutboxEvent(
                UUID.fromString(eventId),
                String.valueOf(entity.getId()),
                KafkaTopics.EXPENSES,
                entity.getUserId(),
                "ExpenseDeleted",
                deletedEvent
        );
        log.info("Deleted expense id={} and queued ExpenseDeleted in outbox", id);
        return true;
    }

    private void saveOutboxEvent(
            UUID id,
            String aggregateId,
            String topic,
            String partitionKey,
            String eventType,
            Object eventPayload
    ) {
        try {
            OutboxEvent outbox = new OutboxEvent();
            outbox.setId(id);
            outbox.setAggregateId(aggregateId);
            outbox.setTopic(topic);
            outbox.setPartitionKey(partitionKey);
            outbox.setEventType(eventType);
            outbox.setPayload(objectMapper.writeValueAsString(eventPayload));
            outbox.setStatus("PENDING");
            outbox.setCreatedAt(Instant.now());
            outboxEventRepository.save(outbox);
            log.info("Queued {} in outbox id={} aggregateId={} partitionKey={}",
                    eventType, id, aggregateId, partitionKey);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize outbox event " + eventType, e);
        }
    }

    private ParsedInput fromRegex(ExpenseTextParser.ParsedExpense p) {
        return new ParsedInput(
                "EXPENSE",
                p.amount(),
                p.currency(),
                p.category(),
                p.merchant(),
                p.description(),
                p.personalShare(),
                p.debtorShares(),
                null,
                null,
                null,
                "REGEX"
        );
    }

    private List<String> splitCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();
    }

    private String nonBlankOr(String preferred, String fallback) {
        return (preferred != null && !preferred.isBlank()) ? preferred.trim() : fallback;
    }

    private String serializeResponse(ExpenseResponse response) {
        try {
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize ExpenseResponse for idempotency", e);
        }
    }

    private ExpenseResponse deserializeResponse(String json) {
        try {
            return objectMapper.readValue(json, ExpenseResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize cached ExpenseResponse", e);
        }
    }

    private ExpenseResponse toSimpleResponse(Expense entity, List<String> sharedWith) {
        BigDecimal share = entity.getPersonalShare() != null ? entity.getPersonalShare() : entity.getAmount();
        Map<String, BigDecimal> shares = entity.getDebtorShares() != null ? entity.getDebtorShares() : Map.of();
        return new ExpenseResponse(
                entity.getId(),
                entity.getUserId(),
                entity.getAmount(),
                entity.getCurrency(),
                entity.getCategory(),
                entity.getMerchant(),
                entity.getDescription(),
                sharedWith,
                share,
                shares,
                "DB",
                entity.getCreatedAt()
        );
    }
}
