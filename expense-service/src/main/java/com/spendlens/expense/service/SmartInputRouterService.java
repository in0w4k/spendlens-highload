package com.spendlens.expense.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.spendlens.expense.dto.CreateExpenseRequest;
import com.spendlens.expense.dto.ExpenseResponse;
import com.spendlens.expense.dto.ParsedInput;
import com.spendlens.expense.dto.SmartInputResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Service
public class SmartInputRouterService {

    private final ExpenseAppService expenseAppService;
    private final GroqExpenseParser groqParser;
    private final RestClient restClient;
    private final String budgetServiceUrl;
    private final String subscriptionServiceUrl;
    private final String debtServiceUrl;

    public SmartInputRouterService(
            ExpenseAppService expenseAppService,
            GroqExpenseParser groqParser,
            @Value("${spendlens.budget-service.url:http://localhost:8082}") String budgetServiceUrl,
            @Value("${spendlens.subscription-service.url:http://localhost:8083}") String subscriptionServiceUrl,
            @Value("${spendlens.debt-service.url:http://localhost:8084}") String debtServiceUrl
    ) {
        this.expenseAppService = expenseAppService;
        this.groqParser = groqParser;
        this.budgetServiceUrl = trimSlash(budgetServiceUrl);
        this.subscriptionServiceUrl = trimSlash(subscriptionServiceUrl);
        this.debtServiceUrl = trimSlash(debtServiceUrl);

        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofSeconds(5));
        rf.setReadTimeout(Duration.ofSeconds(15));
        this.restClient = RestClient.builder().requestFactory(rf).build();
    }

    public SmartInputResponse handle(String rawUserId, String rawText) {
        String userId = (rawUserId == null || rawUserId.isBlank()) ? "demo-user" : rawUserId.trim();
        if (rawText == null || rawText.isBlank()) {
            return new SmartInputResponse("ERROR", "Введи текст расхода или возврата долга.", null);
        }

        Optional<ParsedInput> groqResult = groqParser.tryParse(rawText);
        if (groqResult.isPresent()) {
            ParsedInput p = groqResult.get();
            switch (p.intent()) {
                case "ADD_DEBT" -> {
                    return handleAddDebt(userId, p);
                }
                case "REPAYMENT_RECEIVED" -> {
                    return handleRepayment(userId, p);
                }
                case "UPDATE_SUBSCRIPTION" -> {
                    return handleSubscriptionUpdate(userId, p);
                }
                case "SET_BUDGET" -> {
                    return handleSetBudget(userId, p);
                }
                case "UNKNOWN" -> {
                    String hint = p.replyHint() != null ? p.replyHint() : "Не понял запрос. Укажи трату, долг или возврат.";
                    return new SmartInputResponse("UNKNOWN", hint, null);
                }
                default -> {
                }
            }
        }

        try {
            CreateExpenseRequest req = new CreateExpenseRequest(userId, rawText, null, null, null, null, null, null);
            ExpenseResponse saved = groqResult.isPresent()
                    ? expenseAppService.recordWithParsedInput(req, groqResult.get())
                    : expenseAppService.recordExpense(req);
            BigDecimal share = saved.personalShare() != null ? saved.personalShare() : saved.amount();
            String msg = String.format("%s: %s ₸ (твоя доля %s ₸)",
                    saved.merchant(), saved.amount(), share);
            return new SmartInputResponse("EXPENSE", msg, saved);
        } catch (IllegalArgumentException ex) {
            return new SmartInputResponse("ERROR", "Не удалось распознать сумму или команду.", null);
        }
    }

    private SmartInputResponse handleAddDebt(String userId, ParsedInput p) {
        if (p.repaymentFrom() == null || p.repaymentFrom().isBlank()
                || p.amount() == null || p.amount().compareTo(BigDecimal.ZERO) <= 0) {
            return new SmartInputResponse("ERROR", "Укажи имя должника и сумму, например: «Райымбек должен мне 1200».", null);
        }
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("userId", userId);
            body.put("friendName", p.repaymentFrom());
            body.put("amount", p.amount());
            body.put("currency", p.currency());
            if (p.description() != null && !p.description().isBlank()) {
                body.put("note", p.description());
            }

            JsonNode res = restClient.post()
                    .uri(URI.create(debtServiceUrl + "/api/v1/debts"))
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);

            String friend = res != null ? res.path("friendName").asText(p.repaymentFrom()) : p.repaymentFrom();
            String remaining = res != null ? res.path("remainingBalance").asText(p.amount().toPlainString()) : p.amount().toPlainString();
            String msg = String.format("Долг записан: %s · %s ₸", friend, remaining);
            return new SmartInputResponse("ADD_DEBT", msg, null);
        } catch (Exception ex) {
            return new SmartInputResponse("ERROR", "Не удалось записать долг для " + p.repaymentFrom(), null);
        }
    }

    private SmartInputResponse handleRepayment(String userId, ParsedInput p) {
        if (p.repaymentFrom() == null || p.repaymentFrom().isBlank()) {
            return new SmartInputResponse("ERROR", "Укажи имя того, кто вернул долг.", null);
        }
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("userId", userId);
            body.put("friendName", p.repaymentFrom());
            body.put("note", "Smart Input");
            if (p.amount() != null && p.amount().compareTo(BigDecimal.ZERO) > 0) {
                body.put("amount", p.amount());
            }

            JsonNode res = restClient.post()
                    .uri(URI.create(debtServiceUrl + "/api/v1/repayments"))
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);

            String friend = res != null ? res.path("friendName").asText(p.repaymentFrom()) : p.repaymentFrom();
            String remaining = res != null ? res.path("remainingBalance").asText("0") : "0";
            String status = res != null ? res.path("status").asText("SETTLED") : "SETTLED";
            String msg = "SETTLED".equalsIgnoreCase(status)
                    ? String.format("Долг закрыт: %s (остаток 0 ₸)", friend)
                    : String.format("Возврат учтён: %s · остаток %s ₸", friend, remaining);
            return new SmartInputResponse("REPAYMENT_RECEIVED", msg, null);
        } catch (Exception ex) {
            return new SmartInputResponse("ERROR", "Не нашёл активный долг для " + p.repaymentFrom(), null);
        }
    }

    private SmartInputResponse handleSubscriptionUpdate(String userId, ParsedInput p) {
        if (p.merchant() == null || p.billingDay() == null) {
            return new SmartInputResponse("ERROR", "Уточни название подписки и число списания.", null);
        }
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("userId", userId);
            body.put("merchant", p.merchant());
            body.put("billingDay", p.billingDay());
            if (p.amount() != null && p.amount().compareTo(BigDecimal.ZERO) > 0) {
                body.put("amount", p.amount());
            }
            JsonNode res = restClient.put()
                    .uri(URI.create(subscriptionServiceUrl + "/api/v1/subscriptions/schedule"))
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            String merchant = res != null ? res.path("merchant").asText(p.merchant()) : p.merchant();
            String nextDate = res != null ? res.path("nextChargeDate").asText("") : "";
            return new SmartInputResponse("UPDATE_SUBSCRIPTION",
                    String.format("Подписка %s обновлена: след. списание %s", merchant, nextDate), null);
        } catch (Exception ex) {
            return new SmartInputResponse("ERROR", "Подписка \"" + p.merchant() + "\" не найдена.", null);
        }
    }

    private SmartInputResponse handleSetBudget(String userId, ParsedInput p) {
        if (p.amount() == null || p.amount().compareTo(BigDecimal.ZERO) <= 0) {
            return new SmartInputResponse("ERROR", "Укажи положительный лимит бюджета.", null);
        }
        try {
            JsonNode res = restClient.put()
                    .uri(URI.create(budgetServiceUrl + "/api/v1/budgets"))
                    .body(Map.of(
                            "userId", userId,
                            "category", p.category(),
                            "monthlyLimit", p.amount(),
                            "currency", p.currency()
                    ))
                    .retrieve()
                    .body(JsonNode.class);
            String category = res != null ? res.path("category").asText(p.category()) : p.category();
            String limit = res != null ? res.path("monthlyLimit").asText(p.amount().toPlainString()) : p.amount().toPlainString();
            return new SmartInputResponse("SET_BUDGET",
                    String.format("Лимит для %s: %s %s", category, limit, p.currency()), null);
        } catch (Exception ex) {
            return new SmartInputResponse("ERROR", "Не удалось обновить лимит бюджета.", null);
        }
    }

    private String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
