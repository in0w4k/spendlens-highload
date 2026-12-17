package com.spendlens.expense.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.spendlens.expense.dto.CreateExpenseRequest;
import com.spendlens.expense.dto.ExpenseResponse;
import com.spendlens.expense.dto.ParsedInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class TelegramExpensePoller {

    private static final Logger log = LoggerFactory.getLogger(TelegramExpensePoller.class);
    private static final Pattern REPAY_PATTERN = Pattern.compile("^/repay\\s+(.+?)\\s+(\\d+(?:[.,]\\d+)?)$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Map<String, Object> REMOVE_KEYBOARD = Map.of("remove_keyboard", true);

    private final ExpenseAppService expenseAppService;
    private final GroqExpenseParser groqParser;
    private final RestClient restClient;
    private final String botToken;
    private final String budgetServiceUrl;
    private final String subscriptionServiceUrl;
    private final String debtServiceUrl;
    private long lastUpdateOffset = 0L;

    public TelegramExpensePoller(
            ExpenseAppService expenseAppService,
            GroqExpenseParser groqParser,
            @Value("${spendlens.telegram.bot-token:}") String botToken,
            @Value("${spendlens.budget-service.url:http://localhost:8082}") String budgetServiceUrl,
            @Value("${spendlens.subscription-service.url:http://localhost:8083}") String subscriptionServiceUrl,
            @Value("${spendlens.debt-service.url:http://localhost:8084}") String debtServiceUrl
    ) {
        this.expenseAppService = expenseAppService;
        this.groqParser = groqParser;
        this.botToken = botToken == null ? "" : botToken.trim();
        this.budgetServiceUrl = trimSlash(budgetServiceUrl);
        this.subscriptionServiceUrl = trimSlash(subscriptionServiceUrl);
        this.debtServiceUrl = trimSlash(debtServiceUrl);

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(5));
        requestFactory.setReadTimeout(Duration.ofSeconds(15));
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();

        if (this.botToken.isBlank()) {
            log.info("TelegramExpensePoller initialized: DISABLED (no bot token)");
        } else {
            log.info("TelegramExpensePoller initialized: ENABLED (polling every 3s, groq={})", groqParser.isEnabled());
        }
    }

    @Scheduled(fixedDelay = 3000)
    public void pollUpdates() {
        if (botToken.isBlank()) {
            return;
        }
        try {
            String url = "https://api.telegram.org/bot" + botToken + "/getUpdates?timeout=0&offset=" + lastUpdateOffset;
            JsonNode root = restClient.get().uri(URI.create(url)).retrieve().body(JsonNode.class);
            if (root == null || !root.path("ok").asBoolean(false)) {
                return;
            }
            for (JsonNode update : root.path("result")) {
                long updateId = update.path("update_id").asLong();
                lastUpdateOffset = Math.max(lastUpdateOffset, updateId + 1);

                if (update.hasNonNull("callback_query")) {
                    handleCallbackQuery(update.path("callback_query"));
                    continue;
                }

                JsonNode message = update.hasNonNull("message") ? update.path("message") : update.path("edited_message");
                String text = message.path("text").asText("").trim();
                long chatId = message.path("chat").path("id").asLong(0L);
                if (text.isBlank() || chatId == 0L) {
                    continue;
                }

                log.info("Telegram update received: updateId={} chatId={} text={}", updateId, chatId, text);
                String userId = "tg-" + chatId;

                if (text.startsWith("/start") || text.startsWith("/help")) {
                    sendReply(chatId, """
                            SpendLens готов! (chatId: %d)
                            Открой приложение кнопкой SpendLens слева от поля ввода или напиши сюда обычным текстом: трату, долг, возврат или лимит.""".formatted(chatId), REMOVE_KEYBOARD);
                    continue;
                }

                if ("/stats".equalsIgnoreCase(text) || "/budget".equalsIgnoreCase(text)) {
                    sendReply(chatId, fetchBudgetSummary(userId), REMOVE_KEYBOARD);
                    continue;
                }
                if ("/subs".equalsIgnoreCase(text) || "/subscriptions".equalsIgnoreCase(text)) {
                    sendReply(chatId, fetchSubscriptionsSummary(userId), REMOVE_KEYBOARD);
                    continue;
                }
                if ("/debts".equalsIgnoreCase(text)) {
                    sendDebtsWithInlineButtons(chatId, userId);
                    continue;
                }
                if ("/history".equalsIgnoreCase(text)) {
                    sendReply(chatId, fetchExpensesSummary(userId), REMOVE_KEYBOARD);
                    continue;
                }
                if (text.toLowerCase().startsWith("/repay")) {
                    handleSlashRepayment(chatId, userId, text);
                    continue;
                }

                handleNaturalLanguageMessage(chatId, userId, text);
            }
        } catch (Exception ex) {
            log.warn("Telegram poll skipped: {}", ex.getMessage());
        }
    }

    private void handleCallbackQuery(JsonNode cb) {
        String callbackId = cb.path("id").asText("");
        String data = cb.path("data").asText("");
        long chatId = cb.path("message").path("chat").path("id").asLong(0L);
        String userId = "tg-" + chatId;

        try {
            if (data.startsWith("del_exp:") && chatId != 0L) {
                long expId = Long.parseLong(data.substring("del_exp:".length()));
                boolean deleted = expenseAppService.deleteById(expId);
                answerCallback(callbackId, deleted ? "Трата #" + expId + " удалена" : "Трата уже удалена");
                sendReply(chatId, deleted ? "Трата #" + expId + " удалена." : "Трата #" + expId + " не найдена.", REMOVE_KEYBOARD);
                return;
            }
            if (data.startsWith("settle_debt:") && chatId != 0L) {
                String[] parts = data.split(":", 3);
                if (parts.length == 3) {
                    String friendName = parts[1];
                    BigDecimal amount = new BigDecimal(parts[2]);
                    answerCallback(callbackId, "Закрываем долг: " + friendName);
                    executeRepayment(chatId, userId, friendName, amount, "Telegram button");
                    return;
                }
            }
            answerCallback(callbackId, "Готово");
        } catch (Exception ex) {
            log.warn("Callback query error data={}: {}", data, ex.getMessage());
            answerCallback(callbackId, "Ошибка обработки");
        }
    }

    private void handleNaturalLanguageMessage(long chatId, String userId, String text) {
        Optional<ParsedInput> groqResult = groqParser.tryParse(text);
        if (groqResult.isPresent()) {
            ParsedInput p = groqResult.get();
            switch (p.intent()) {
                case "UPDATE_SUBSCRIPTION" -> {
                    handleSubscriptionUpdate(chatId, userId, p);
                    return;
                }
                case "SET_BUDGET" -> {
                    handleSetBudget(chatId, userId, p);
                    return;
                }
                case "ADD_DEBT" -> {
                    handleAddDebt(chatId, userId, p);
                    return;
                }
                case "REPAYMENT_RECEIVED" -> {
                    if (p.repaymentFrom() != null && !p.repaymentFrom().isBlank()) {
                        executeRepayment(chatId, userId, p.repaymentFrom(), p.amount(), "Telegram (AI)");
                    } else {
                        sendReply(chatId, "Укажи имя того, кто вернул долг.", REMOVE_KEYBOARD);
                    }
                    return;
                }
                case "UNKNOWN" -> {
                    String hint = p.replyHint() != null ? p.replyHint()
                            : "Не понял запрос. Напиши трату с суммой, долг или возврат.";
                    sendReply(chatId, hint, REMOVE_KEYBOARD);
                    return;
                }
                default -> {
                }
            }
        }

        try {
            CreateExpenseRequest req = new CreateExpenseRequest(userId, text, null, null, null, null, null, null);
            ExpenseResponse saved = groqResult.isPresent()
                    ? expenseAppService.recordWithParsedInput(req, groqResult.get())
                    : expenseAppService.recordExpense(req);

            StringBuilder sb = new StringBuilder();
            sb.append(String.format("Записано #%d (%s): %s %s [%s] — %s",
                    saved.id(), saved.parsedBy(), saved.amount(), saved.currency(), saved.category(), saved.merchant()));
            if (saved.personalShare() != null) {
                sb.append(String.format("\nТвоя доля в бюджет: %s %s", saved.personalShare(), saved.currency()));
            }
            if (saved.debtorShares() != null && !saved.debtorShares().isEmpty()) {
                sb.append("\nДолги:");
                saved.debtorShares().forEach((name, amt) ->
                        sb.append(String.format("\n • %s: +%s %s", name, amt, saved.currency())));
            }

            Map<String, Object> inlineKeyboard = Map.of(
                    "inline_keyboard", List.of(
                            List.of(Map.of("text", "❌ Удалить #" + saved.id(), "callback_data", "del_exp:" + saved.id()))
                    )
            );
            sendReply(chatId, sb.toString(), inlineKeyboard);
        } catch (IllegalArgumentException ex) {
            sendReply(chatId, "Не смог распознать сумму. Напиши название и сумму траты.", REMOVE_KEYBOARD);
        }
    }

    private void handleAddDebt(long chatId, String userId, ParsedInput p) {
        if (p.repaymentFrom() == null || p.repaymentFrom().isBlank()
                || p.amount() == null || p.amount().compareTo(BigDecimal.ZERO) <= 0) {
            sendReply(chatId, "Укажи имя должника и сумму.", REMOVE_KEYBOARD);
            return;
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
            sendReply(chatId, String.format("Долг записан: %s · %s ₸", friend, remaining), REMOVE_KEYBOARD);
        } catch (Exception ex) {
            sendReply(chatId, "Не удалось записать долг для \"" + p.repaymentFrom() + "\"", REMOVE_KEYBOARD);
        }
    }

    private void handleSubscriptionUpdate(long chatId, String userId, ParsedInput p) {
        if (p.merchant() == null || p.billingDay() == null) {
            sendReply(chatId, "Уточни название подписки и число месяца (например: \"у Spotify списание 15 числа\").", REMOVE_KEYBOARD);
            return;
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

            if (res != null) {
                sendReply(chatId, String.format("Обновлена подписка %s: списание %d-го числа, след. дата: %s (%s %s)",
                        res.path("merchant").asText(p.merchant()),
                        p.billingDay(),
                        res.path("nextChargeDate").asText(),
                        res.path("amount").asText(),
                        res.path("currency").asText("KZT")), REMOVE_KEYBOARD);
            }
        } catch (Exception ex) {
            sendReply(chatId, "Не нашёл подписку \"" + p.merchant() + "\". Сначала добавь её, например: \"" + p.merchant() + " 2500\".", REMOVE_KEYBOARD);
        }
    }

    private void handleSetBudget(long chatId, String userId, ParsedInput p) {
        if (p.amount() == null || p.amount().compareTo(BigDecimal.ZERO) <= 0) {
            sendReply(chatId, "Укажи сумму лимита, например: \"лимит на еду 80000\".", REMOVE_KEYBOARD);
            return;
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
            if (res != null) {
                sendReply(chatId, String.format("Установлен лимит для %s: %s %s/мес",
                        res.path("category").asText(p.category()),
                        res.path("monthlyLimit").asText(),
                        res.path("currency").asText("KZT")), REMOVE_KEYBOARD);
            }
        } catch (Exception ex) {
            sendReply(chatId, "Не удалось обновить лимит: " + ex.getMessage(), REMOVE_KEYBOARD);
        }
    }

    private void handleSlashRepayment(long chatId, String userId, String text) {
        Matcher matcher = REPAY_PATTERN.matcher(text);
        if (!matcher.matches()) {
            sendReply(chatId, "Формат: /repay <Имя> <Сумма>", REMOVE_KEYBOARD);
            return;
        }
        String friendName = matcher.group(1).trim();
        BigDecimal amount = new BigDecimal(matcher.group(2).replace(",", "."));
        executeRepayment(chatId, userId, friendName, amount, "Telegram /repay");
    }

    private void executeRepayment(long chatId, String userId, String friendName, BigDecimal amount, String note) {
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("userId", userId);
            body.put("friendName", friendName);
            body.put("note", note);
            if (amount != null && amount.compareTo(BigDecimal.ZERO) > 0) {
                body.put("amount", amount);
            }

            JsonNode res = restClient.post()
                    .uri(URI.create(debtServiceUrl + "/api/v1/repayments"))
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            if (res != null) {
                String friend = res.path("friendName").asText(friendName);
                String status = res.path("status").asText("UPDATED");
                String remaining = res.path("remainingBalance").asText("0");
                String msg = "SETTLED".equalsIgnoreCase(status)
                        ? String.format("Долг закрыт: %s (остаток 0 ₸)", friend)
                        : String.format("Возврат учтён: %s. Статус: %s (остаток: %s ₸)", friend, status, remaining);
                sendReply(chatId, msg, REMOVE_KEYBOARD);
            }
        } catch (Exception ex) {
            sendReply(chatId, "Не нашёл активный долг для \"" + friendName + "\"", REMOVE_KEYBOARD);
        }
    }

    private String fetchBudgetSummary(String userId) {
        try {
            JsonNode stats = restClient.get().uri(URI.create(budgetServiceUrl + "/api/v1/budgets/" + userId + "/stats")).retrieve().body(JsonNode.class);
            JsonNode budgets = restClient.get().uri(URI.create(budgetServiceUrl + "/api/v1/budgets/" + userId)).retrieve().body(JsonNode.class);
            if (stats == null || !stats.isArray() || stats.isEmpty()) {
                return "Пока нет данных по бюджету — отправь первую трату.";
            }
            StringBuilder sb = new StringBuilder("📊 Твои траты за месяц (без долей должников):\n");
            for (JsonNode s : stats) {
                String cat = s.path("category").asText();
                String spent = s.path("totalPersonalSpent").asText("0");
                int tx = s.path("txCount").asInt(0);
                String limit = findLimit(budgets, cat);
                sb.append(String.format("• %s: %s / %s KZT (%d шт.)\n", cat, spent, limit, tx));
            }
            return sb.toString().trim();
        } catch (Exception ex) {
            return "Не удалось получить бюджет: " + ex.getMessage();
        }
    }

    private String findLimit(JsonNode budgets, String category) {
        if (budgets != null && budgets.isArray()) {
            for (JsonNode b : budgets) {
                if (category.equalsIgnoreCase(b.path("category").asText())) {
                    return b.path("monthlyLimit").asText("—");
                }
            }
        }
        return "—";
    }

    private String fetchSubscriptionsSummary(String userId) {
        try {
            JsonNode subs = restClient.get().uri(URI.create(subscriptionServiceUrl + "/api/v1/subscriptions/" + userId)).retrieve().body(JsonNode.class);
            if (subs == null || !subs.isArray() || subs.isEmpty()) {
                return "Активных подписок пока не найдено.";
            }
            StringBuilder sb = new StringBuilder("🔁 Найденные подписки:\n");
            for (JsonNode s : subs) {
                sb.append(String.format("• %s — %s %s (след. списание: %s, %s)\n",
                        s.path("merchant").asText(),
                        s.path("amount").asText(),
                        s.path("currency").asText("KZT"),
                        s.path("nextChargeDate").asText(),
                        s.path("status").asText()));
            }
            return sb.toString().trim();
        } catch (Exception ex) {
            return "Не удалось получить подписки: " + ex.getMessage();
        }
    }

    private void sendDebtsWithInlineButtons(long chatId, String userId) {
        try {
            JsonNode debts = restClient.get().uri(URI.create(debtServiceUrl + "/api/v1/debts/" + userId)).retrieve().body(JsonNode.class);
            if (debts == null || !debts.isArray() || debts.isEmpty()) {
                sendReply(chatId, "Сейчас тебе никто не должен.", REMOVE_KEYBOARD);
                return;
            }
            StringBuilder sb = new StringBuilder("💸 Долги по общим тратам:\n");
            List<List<Map<String, String>>> rows = new ArrayList<>();
            for (JsonNode d : debts) {
                String friend = d.path("friendName").asText();
                BigDecimal rem = d.path("remainingBalance").decimalValue();
                String curr = d.path("currency").asText("KZT");
                sb.append(String.format("• %s — осталось %s %s (всего %s, вернул %s) [%s]\n",
                        friend, rem, curr, d.path("totalOwed").asText(), d.path("totalRepaid").asText(), d.path("status").asText()));
                if (rem.compareTo(BigDecimal.ZERO) > 0) {
                    String cbData = "settle_debt:" + friend + ":" + rem.toPlainString();
                    if (cbData.getBytes().length <= 64) {
                        rows.add(List.of(Map.of("text", "✅ " + friend + " вернул " + rem + " " + curr, "callback_data", cbData)));
                    }
                }
            }
            Map<String, Object> markup = rows.isEmpty() ? REMOVE_KEYBOARD : Map.of("inline_keyboard", rows);
            sendReply(chatId, sb.toString().trim(), markup);
        } catch (Exception ex) {
            sendReply(chatId, "Не удалось получить долги: " + ex.getMessage(), REMOVE_KEYBOARD);
        }
    }

    private String fetchExpensesSummary(String userId) {
        List<ExpenseResponse> list = expenseAppService.findByUserId(userId);
        if (list.isEmpty()) {
            return "История трат пока пустая.";
        }
        StringBuilder sb = new StringBuilder("🧾 Последние траты:\n");
        list.stream().limit(8).forEach(e ->
                sb.append(String.format("• #%d: %s %s [%s] — %s\n",
                        e.id(), e.amount(), e.currency(), e.category(), e.merchant())));
        return sb.toString().trim();
    }

    private String trimSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private void answerCallback(String callbackId, String text) {
        if (callbackId == null || callbackId.isBlank()) {
            return;
        }
        try {
            String url = "https://api.telegram.org/bot" + botToken + "/answerCallbackQuery";
            restClient.post().uri(URI.create(url)).body(Map.of("callback_query_id", callbackId, "text", text)).retrieve().toBodilessEntity();
        } catch (Exception ex) {
            log.warn("answerCallbackQuery failed: {}", ex.getMessage());
        }
    }

    private void sendReply(long chatId, String text, Map<String, Object> replyMarkup) {
        try {
            String url = "https://api.telegram.org/bot" + botToken + "/sendMessage";
            var response = restClient.post()
                    .uri(URI.create(url))
                    .body(Map.of(
                            "chat_id", chatId,
                            "text", text,
                            "reply_markup", replyMarkup
                    ))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Telegram reply sent: chatId={} status={}", chatId, response.getStatusCode());
        } catch (Exception ex) {
            log.warn("Failed to send Telegram reply: {}", ex.getMessage());
        }
    }
}
