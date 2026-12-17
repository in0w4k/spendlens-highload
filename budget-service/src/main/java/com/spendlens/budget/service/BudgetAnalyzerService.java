package com.spendlens.budget.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.spendlens.events.BudgetRiskDetectedEvent;
import com.spendlens.events.ExpenseDeletedEvent;
import com.spendlens.events.ExpenseRecordedEvent;
import com.spendlens.events.KafkaTopics;
import com.spendlens.budget.dto.UpdateBudgetRequest;
import com.spendlens.budget.entity.Budget;
import com.spendlens.budget.entity.ProcessedEvent;
import com.spendlens.budget.entity.SpendingStat;
import com.spendlens.budget.repository.BudgetRepository;
import com.spendlens.budget.repository.ProcessedEventRepository;
import com.spendlens.budget.repository.SpendingStatRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class BudgetAnalyzerService {

    private static final Logger log = LoggerFactory.getLogger(BudgetAnalyzerService.class);

    private static final Map<String, BigDecimal> DEFAULT_LIMITS = Map.of(
            "FOOD", new BigDecimal("60000.00"),
            "TRANSPORT", new BigDecimal("30000.00"),
            "SUBSCRIPTION", new BigDecimal("15000.00"),
            "ENTERTAINMENT", new BigDecimal("40000.00"),
            "SHOPPING", new BigDecimal("50000.00"),
            "OTHER", new BigDecimal("50000.00")
    );

    private static final Map<String, String> CATEGORY_RU = Map.of(
            "FOOD", "Еда",
            "TRANSPORT", "Транспорт",
            "SUBSCRIPTION", "Подписки",
            "ENTERTAINMENT", "Развлечения",
            "SHOPPING", "Покупки",
            "OTHER", "Другое"
    );
    private final BudgetRepository budgetRepository;
    private final SpendingStatRepository statRepository;
    private final ProcessedEventRepository processedEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public BudgetAnalyzerService(
            BudgetRepository budgetRepository,
            SpendingStatRepository statRepository,
            ProcessedEventRepository processedEventRepository,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper
    ) {
        this.budgetRepository = budgetRepository;
        this.statRepository = statRepository;
        this.processedEventRepository = processedEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = KafkaTopics.EXPENSES, groupId = "budget-group")
    @Transactional
    public void onExpenseRecorded(String payload) {
        JsonNode root;
        try {
            root = objectMapper.readTree(payload);
        } catch (Exception ex) {
            log.error("Failed to parse expense event payload: {}", ex.getMessage());
            return;
        }

        String eventType = root.path("eventType").asText("ExpenseRecorded");
        if ("ExpenseDeleted".equals(eventType)) {
            try {
                ExpenseDeletedEvent deleted = objectMapper.treeToValue(root, ExpenseDeletedEvent.class);
                handleExpenseDeleted(deleted);
            } catch (Exception ex) {
                log.error("Failed to deserialize ExpenseDeletedEvent: {}", ex.getMessage());
            }
            return;
        }

        ExpenseRecordedEvent event;
        try {
            event = objectMapper.treeToValue(root, ExpenseRecordedEvent.class);
        } catch (Exception ex) {
            log.error("Failed to deserialize ExpenseRecordedEvent: {}", ex.getMessage());
            return;
        }

        if (processedEventRepository.existsById(event.eventId())) {
            log.debug("Skipping duplicate eventId={}", event.eventId());
            return;
        }
        processedEventRepository.save(new ProcessedEvent(event.eventId(), Instant.now()));

        int participants = 1 + (event.sharedWith() == null ? 0 : event.sharedWith().size());
        BigDecimal personalShare = (event.personalShare() != null && event.personalShare().compareTo(BigDecimal.ZERO) > 0)
                ? event.personalShare()
                : event.amount().divide(BigDecimal.valueOf(participants), 2, RoundingMode.HALF_UP);

        Budget budget = budgetRepository.findByUserIdAndCategory(event.userId(), event.category())
                .orElseGet(() -> createDefaultBudget(event.userId(), event.category(), event.currency()));

        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        YearMonth ym = YearMonth.from(today);
        String yearMonthStr = ym.toString();

        SpendingStat stat = statRepository.findByUserIdAndCategoryAndYearMonth(event.userId(), event.category(), yearMonthStr)
                .orElseGet(() -> createEmptyStat(event.userId(), event.category(), yearMonthStr));

        int prevCount = stat.getTxCount();
        BigDecimal prevAverage = stat.getAverageTxAmount();

        BigDecimal newTotal = stat.getTotalPersonalSpent().add(personalShare);
        int newCount = prevCount + 1;
        BigDecimal newAverage = newTotal.divide(BigDecimal.valueOf(newCount), 2, RoundingMode.HALF_UP);

        int dayOfMonth = Math.max(1, today.getDayOfMonth());
        int daysInMonth = ym.lengthOfMonth();
        BigDecimal dailyBurnRate = newTotal.divide(BigDecimal.valueOf(dayOfMonth), 4, RoundingMode.HALF_UP);
        BigDecimal projectedSpend = dailyBurnRate.multiply(BigDecimal.valueOf(daysInMonth)).setScale(2, RoundingMode.HALF_UP);

        int estimatedDaysLeft = dailyBurnRate.compareTo(BigDecimal.ZERO) > 0
                ? budget.getMonthlyLimit().divide(dailyBurnRate, 0, RoundingMode.FLOOR).intValue()
                : daysInMonth;

        stat.setTotalPersonalSpent(newTotal);
        stat.setTxCount(newCount);
        stat.setAverageTxAmount(newAverage);
        stat.setProjectedMonthlySpend(projectedSpend);
        stat.setEstimatedDaysLeft(estimatedDaysLeft);
        stat.setUpdatedAt(Instant.now());
        statRepository.save(stat);

        log.info("Updated budget stats userId={} category={} personalShare={} totalSpent={}/{} (participants={})",
                event.userId(), event.category(), personalShare, newTotal, budget.getMonthlyLimit(), participants);

        String riskType = evaluateRisk(personalShare, newTotal, budget.getMonthlyLimit(), projectedSpend, prevCount, prevAverage, dayOfMonth);
        if (riskType != null) {
            String message = formatRiskMessage(
                    riskType, event.category(), personalShare, newTotal,
                    budget.getMonthlyLimit(), projectedSpend, prevAverage, budget.getCurrency()
            );
            BudgetRiskDetectedEvent riskEvent = new BudgetRiskDetectedEvent(
                    UUID.randomUUID().toString(),
                    "BudgetRiskDetected",
                    event.userId(),
                    event.category(),
                    personalShare,
                    newTotal,
                    budget.getMonthlyLimit(),
                    projectedSpend,
                    estimatedDaysLeft,
                    riskType,
                    message,
                    Instant.now()
            );
            publishRisk(riskEvent);
        }
    }

    private void handleExpenseDeleted(ExpenseDeletedEvent event) {
        if (processedEventRepository.existsById(event.eventId())) {
            log.debug("Skipping duplicate deleted eventId={}", event.eventId());
            return;
        }
        processedEventRepository.save(new ProcessedEvent(event.eventId(), Instant.now()));

        BigDecimal shareToSubtract = (event.personalShare() != null && event.personalShare().compareTo(BigDecimal.ZERO) > 0)
                ? event.personalShare()
                : event.amount();
        if (shareToSubtract == null || shareToSubtract.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }

        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        YearMonth ym = YearMonth.from(today);
        SpendingStat stat = statRepository.findByUserIdAndCategoryAndYearMonth(event.userId(), event.category(), ym.toString())
                .orElseGet(() -> statRepository.findByUserId(event.userId()).stream()
                        .filter(s -> event.category().equalsIgnoreCase(s.getCategory()))
                        .findFirst()
                        .orElse(null));
        if (stat == null) {
            return;
        }

        BigDecimal newTotal = stat.getTotalPersonalSpent().subtract(shareToSubtract).max(BigDecimal.ZERO);
        int newCount = Math.max(0, stat.getTxCount() - 1);
        if (newCount <= 0 || newTotal.compareTo(BigDecimal.ZERO) <= 0) {
            statRepository.delete(stat);
            log.info("Saga rollback removed SpendingStat userId={} category={}", event.userId(), event.category());
            return;
        }

        int dayOfMonth = Math.max(1, today.getDayOfMonth());
        int daysInMonth = ym.lengthOfMonth();
        BigDecimal newAverage = newTotal.divide(BigDecimal.valueOf(newCount), 2, RoundingMode.HALF_UP);
        BigDecimal dailyBurnRate = newTotal.divide(BigDecimal.valueOf(dayOfMonth), 4, RoundingMode.HALF_UP);
        BigDecimal projectedSpend = dailyBurnRate.multiply(BigDecimal.valueOf(daysInMonth)).setScale(2, RoundingMode.HALF_UP);

        BigDecimal limit = budgetRepository.findByUserIdAndCategory(event.userId(), event.category())
                .map(Budget::getMonthlyLimit)
                .orElseGet(() -> DEFAULT_LIMITS.getOrDefault(event.category(), new BigDecimal("50000.00")));
        int estimatedDaysLeft = dailyBurnRate.compareTo(BigDecimal.ZERO) > 0
                ? limit.divide(dailyBurnRate, 0, RoundingMode.FLOOR).intValue()
                : daysInMonth;

        stat.setTotalPersonalSpent(newTotal);
        stat.setTxCount(newCount);
        stat.setAverageTxAmount(newAverage);
        stat.setProjectedMonthlySpend(projectedSpend);
        stat.setEstimatedDaysLeft(estimatedDaysLeft);
        stat.setUpdatedAt(Instant.now());
        statRepository.save(stat);
        log.info("Saga rollback updated SpendingStat userId={} category={} newTotal={} txCount={}",
                event.userId(), event.category(), newTotal, newCount);
    }

    private String formatRiskMessage(
            String riskType,
            String category,
            BigDecimal personalShare,
            BigDecimal newTotal,
            BigDecimal limit,
            BigDecimal projected,
            BigDecimal prevAverage,
            String currency
    ) {
        String catRu = CATEGORY_RU.getOrDefault(category, category);
        String curr = (currency == null || currency.isBlank() || "KZT".equalsIgnoreCase(currency)) ? "₸" : currency;
        return switch (riskType) {
            case "BUDGET_EXCEEDED" -> String.format("Превышен бюджет «%s»: %s / %s %s", catRu, newTotal, limit, curr);
            case "BUDGET_WARNING_80" -> String.format("Почти достигнут лимит «%s»: %s / %s %s", catRu, newTotal, limit, curr);
            case "SPENDING_ANOMALY" -> String.format("Крупная трата в «%s»: %s %s (обычно ~%s)", catRu, personalShare, curr, prevAverage);
            case "HIGH_BURN_RATE" -> String.format("Высокий темп трат в «%s»: прогноз %s %s при лимите %s", catRu, projected, curr, limit);
            default -> String.format("Внимание по бюджету «%s»: %s / %s %s", catRu, newTotal, limit, curr);
        };
    }

    private String evaluateRisk(
            BigDecimal personalShare,
            BigDecimal newTotal,
            BigDecimal limit,
            BigDecimal projected,
            int prevCount,
            BigDecimal prevAverage,
            int dayOfMonth
    ) {
        if (newTotal.compareTo(limit) >= 0) {
            return "BUDGET_EXCEEDED";
        }
        if (newTotal.compareTo(limit.multiply(new BigDecimal("0.80"))) >= 0) {
            return "BUDGET_WARNING_80";
        }
        if (prevCount >= 2 && prevAverage.compareTo(BigDecimal.ZERO) > 0
                && personalShare.compareTo(prevAverage.multiply(new BigDecimal("2.5"))) > 0) {
            return "SPENDING_ANOMALY";
        }
        boolean significantSpent = newTotal.compareTo(limit.multiply(new BigDecimal("0.45"))) >= 0;
        if ((dayOfMonth >= 5 || significantSpent)
                && projected.compareTo(limit.multiply(new BigDecimal("1.10"))) > 0) {
            return "HIGH_BURN_RATE";
        }
        return null;
    }

    private void publishRisk(BudgetRiskDetectedEvent riskEvent) {
        try {
            String json = objectMapper.writeValueAsString(riskEvent);
            kafkaTemplate.send(KafkaTopics.BUDGET_ALERTS, riskEvent.userId(), json);
            log.info("Published BudgetRiskDetected riskType={} category={} userId={}",
                    riskEvent.riskType(), riskEvent.category(), riskEvent.userId());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize BudgetRiskDetectedEvent", ex);
        }
    }

    private Budget createDefaultBudget(String userId, String category, String currency) {
        Budget b = new Budget();
        b.setUserId(userId);
        b.setCategory(category);
        b.setMonthlyLimit(DEFAULT_LIMITS.getOrDefault(category, new BigDecimal("50000.00")));
        b.setCurrency(currency == null || currency.isBlank() ? "KZT" : currency);
        b.setUpdatedAt(Instant.now());
        return budgetRepository.save(b);
    }

    private SpendingStat createEmptyStat(String userId, String category, String yearMonth) {
        SpendingStat s = new SpendingStat();
        s.setUserId(userId);
        s.setCategory(category);
        s.setYearMonth(yearMonth);
        s.setTotalPersonalSpent(BigDecimal.ZERO);
        s.setTxCount(0);
        s.setAverageTxAmount(BigDecimal.ZERO);
        s.setProjectedMonthlySpend(BigDecimal.ZERO);
        s.setEstimatedDaysLeft(30);
        s.setUpdatedAt(Instant.now());
        return s;
    }

    @Transactional
    public Budget upsertBudget(UpdateBudgetRequest request) {
        String userId = (request.userId() == null || request.userId().isBlank()) ? "demo-user" : request.userId().trim();
        String category = request.category().trim().toUpperCase();
        Budget budget = budgetRepository.findByUserIdAndCategory(userId, category)
                .orElseGet(() -> {
                    Budget b = new Budget();
                    b.setUserId(userId);
                    b.setCategory(category);
                    return b;
                });
        budget.setMonthlyLimit(request.monthlyLimit());
        budget.setCurrency(request.currency() == null || request.currency().isBlank() ? "KZT" : request.currency().toUpperCase());
        budget.setUpdatedAt(Instant.now());
        return budgetRepository.save(budget);
    }

    public List<Budget> getBudgets(String userId) {
        return budgetRepository.findByUserId(userId);
    }

    public List<SpendingStat> getStats(String userId) {
        return statRepository.findByUserId(userId);
    }
}
