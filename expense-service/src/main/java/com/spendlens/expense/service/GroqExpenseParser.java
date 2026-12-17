package com.spendlens.expense.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.spendlens.expense.dto.ParsedInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
public class GroqExpenseParser {

    private static final Logger log = LoggerFactory.getLogger(GroqExpenseParser.class);
    private static final URI GROQ_URI = URI.create("https://api.groq.com/openai/v1/chat/completions");
    private static final Set<String> VALID_CATEGORIES = Set.of(
            "FOOD", "TRANSPORT", "SUBSCRIPTION", "ENTERTAINMENT", "SHOPPING", "OTHER"
    );
    private static final Set<String> VALID_INTENTS = Set.of(
            "EXPENSE", "ADD_DEBT", "REPAYMENT_RECEIVED", "UPDATE_SUBSCRIPTION", "SET_BUDGET", "UNKNOWN"
    );

    private static final String SYSTEM_PROMPT = """
            You are a smart financial message router for SpendLens (Kazakhstan, default currency KZT).
            Classify the user's message into ONE intent and return ONLY a valid JSON object:
            {
              "intent": "EXPENSE" | "ADD_DEBT" | "REPAYMENT_RECEIVED" | "UPDATE_SUBSCRIPTION" | "SET_BUDGET" | "UNKNOWN",
              "amount": number or null,
              "currency": "KZT" | "USD" | "EUR" | "RUB",
              "category": "FOOD" | "TRANSPORT" | "SUBSCRIPTION" | "ENTERTAINMENT" | "SHOPPING" | "OTHER",
              "merchant": string or null,
              "description": string or null,
              "personalShare": number or null,
              "debtorShares": { "<PersonName>": number },
              "repaymentFrom": string or null,
              "billingDay": integer (1..31) or null,
              "replyHint": string or null (short friendly Russian message when intent is UNKNOWN)
            }

            Strict classification rules:
            1. UPDATE_SUBSCRIPTION: ONLY when the user changes the billing day/date of an ALREADY existing subscription WITHOUT paying/recording a price right now (no expense amount mentioned, e.g. "у Spotify списание 15 числа", "поменяй дату Netflix на 20 число"). Set merchant ("Spotify", "Netflix"), billingDay (integer 1..31), amount=null. NEVER classify a subscription message that includes a price (e.g. "подписка google ai pro 2500") as UPDATE_SUBSCRIPTION!
            2. SET_BUDGET: The user sets or changes a monthly category limit (e.g. "лимит на еду 80000", "поставь бюджет на транспорт 35000"). Set category (FOOD/TRANSPORT/SUBSCRIPTION/ENTERTAINMENT/SHOPPING/OTHER) and amount.
            3. ADD_DEBT: Someone owes the user money directly WITHOUT recording a new expense (e.g. "Райымбек должен мне 1166.67", "занял Данияру 5000", "Алишер должен 2000 за такси"). Set intent="ADD_DEBT", repaymentFrom (nominative capitalized name, e.g. "Райымбек"), amount (positive number), currency ("KZT"), description (short optional reason or null).
            4. REPAYMENT_RECEIVED: Someone returned or settled money owed to the user.
               - With explicit amount (e.g. "Райымбек вернул 1167", "Данияр скинул мне 4000"): set intent="REPAYMENT_RECEIVED", repaymentFrom="Райымбек" (nominative capitalized name), amount=1167.
               - Without explicit amount / full settlement (e.g. "Райымбек погасил свой долг", "Райымбек вернул все", "Мама закрыла долг"): set intent="REPAYMENT_RECEIVED", repaymentFrom="Райымбек", amount=null.
            5. EXPENSE: The user spent money now, INCLUDING ANY subscription purchase or payment that mentions an amount (e.g. "подписка google ai pro 2500", "подписка google ai pro 2500 списание 1 числа", "Spotify 1990").
               - If it is a subscription with a price, set intent="EXPENSE", category="SUBSCRIPTION", amount=2500, merchant="Google AI Pro", and set billingDay (integer 1..31) if a day of month is mentioned (else null).
               - ALWAYS set "merchant" to a short clean display title (1-3 words, e.g. "Яндекс Плюс", "Такси", "Суши", "Магазин", "Google AI Pro") — NEVER return "General" if any product/service/place/topic is mentioned.
               - Set "description" to a brief 2-4 word summary, NEVER copy a long raw sentence verbatim.
               - Unequal split: e.g. "яндекс плюс 3500 (я, мама, райымбек), за маму плачу я, скидывает только райымбек" -> 3500/3 = 1166.67 per person; personalShare = 2333.33 (self + Мама), debtorShares = {"Райымбек": 1166.67}. Never add Мама to debtorShares.
               - Paying someone for the user's own expense: e.g. "Даниилу скинул за магазин 2000" -> intent="EXPENSE", amount=2000, personalShare=2000, debtorShares={}, category="SHOPPING", merchant="Магазин (Даниил)".
            6. UNKNOWN: Greeting, question, or message with no clear financial amount/action. Set replyHint in Russian explaining how to phrase the command.
            """;

    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final String apiKey;
    private final String model;

    public GroqExpenseParser(
            ObjectMapper objectMapper,
            @Value("${spendlens.groq.api-key:}") String apiKey,
            @Value("${spendlens.groq.model:openai/gpt-oss-120b}") String model
    ) {
        this.objectMapper = objectMapper;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = (model == null || model.isBlank()) ? "openai/gpt-oss-120b" : model.trim();

        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofSeconds(5));
        rf.setReadTimeout(Duration.ofSeconds(15));
        this.restClient = RestClient.builder().requestFactory(rf).build();

        log.info("GroqExpenseParser initialized: {} (model={})",
                this.apiKey.isBlank() ? "DISABLED (fallback to regex)" : "ENABLED", this.model);
    }

    public boolean isEnabled() {
        return !apiKey.isBlank();
    }

    public Optional<ParsedInput> tryParse(String rawText) {
        if (apiKey.isBlank() || rawText == null || rawText.isBlank()) {
            return Optional.empty();
        }
        try {
            Map<String, Object> body = Map.of(
                    "model", model,
                    "temperature", 0,
                    "response_format", Map.of("type", "json_object"),
                    "messages", List.of(
                            Map.of("role", "system", "content", SYSTEM_PROMPT),
                            Map.of("role", "user", "content", rawText.trim())
                    )
            );

            JsonNode response = restClient.post()
                    .uri(GROQ_URI)
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);

            String content = response == null ? ""
                    : response.path("choices").path(0).path("message").path("content").asText("");
            if (content.isBlank()) {
                return Optional.empty();
            }

            JsonNode json = objectMapper.readTree(content);
            String rawIntent = json.path("intent").asText("EXPENSE").trim().toUpperCase(Locale.ROOT);
            String intent = VALID_INTENTS.contains(rawIntent) ? rawIntent : "UNKNOWN";

            BigDecimal amount = readDecimal(json.get("amount"));
            if (("EXPENSE".equals(intent) || "ADD_DEBT".equals(intent))
                    && (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0)) {
                intent = "UNKNOWN";
            }

            String currency = json.path("currency").asText("KZT").trim().toUpperCase(Locale.ROOT);
            if (currency.isBlank()) {
                currency = "KZT";
            }

            String rawCategory = json.path("category").asText("OTHER").trim().toUpperCase(Locale.ROOT);
            String category = VALID_CATEGORIES.contains(rawCategory) ? rawCategory : "OTHER";

            if ("UPDATE_SUBSCRIPTION".equals(intent) && amount != null && amount.compareTo(BigDecimal.ZERO) > 0) {
                intent = "EXPENSE";
                category = "SUBSCRIPTION";
            }

            String merchant = textOrNull(json.get("merchant"));
            if ("EXPENSE".equals(intent) && merchant == null) {
                merchant = "General";
            }

            String description = textOrNull(json.get("description"));
            if (description == null) {
                description = rawText.trim();
            }

            Map<String, BigDecimal> debtorShares = new LinkedHashMap<>();
            JsonNode debtorsNode = json.path("debtorShares");
            if ("EXPENSE".equals(intent) && debtorsNode.isObject()) {
                debtorsNode.fields().forEachRemaining(entry -> {
                    BigDecimal val = readDecimal(entry.getValue());
                    String name = entry.getKey() == null ? "" : entry.getKey().trim();
                    if (!name.isBlank() && val != null && val.compareTo(BigDecimal.ZERO) > 0) {
                        debtorShares.put(name, val.setScale(2, RoundingMode.HALF_UP));
                    }
                });
            }

            BigDecimal personalShare = readDecimal(json.get("personalShare"));
            if ("EXPENSE".equals(intent)) {
                BigDecimal debtorsSum = debtorShares.values().stream()
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                if (debtorsSum.compareTo(BigDecimal.ZERO) > 0) {
                    BigDecimal expectedPersonal = amount.subtract(debtorsSum)
                            .max(BigDecimal.ZERO)
                            .setScale(2, RoundingMode.HALF_UP);
                    if (personalShare == null
                            || personalShare.subtract(expectedPersonal).abs().compareTo(new BigDecimal("0.05")) > 0) {
                        personalShare = expectedPersonal;
                    }
                } else if (personalShare == null || personalShare.compareTo(BigDecimal.ZERO) <= 0) {
                    personalShare = amount;
                }
            } else {
                personalShare = BigDecimal.ZERO;
            }

            String repaymentFrom = textOrNull(json.get("repaymentFrom"));
            Integer billingDay = null;
            if (json.hasNonNull("billingDay") && json.get("billingDay").canConvertToInt()) {
                int day = json.get("billingDay").asInt();
                if (day >= 1 && day <= 31) {
                    billingDay = day;
                }
            }
            String replyHint = textOrNull(json.get("replyHint"));

            ParsedInput parsed = new ParsedInput(
                    intent,
                    amount == null ? null : amount.setScale(2, RoundingMode.HALF_UP),
                    currency,
                    category,
                    merchant,
                    description,
                    personalShare == null ? BigDecimal.ZERO : personalShare.setScale(2, RoundingMode.HALF_UP),
                    debtorShares,
                    repaymentFrom,
                    billingDay,
                    replyHint,
                    "GROQ"
            );
            log.info("Groq parsed \"{}\" -> intent={} amount={} category={} merchant={} billingDay={} personalShare={} debtors={}",
                    rawText, parsed.intent(), parsed.amount(), parsed.category(), parsed.merchant(),
                    parsed.billingDay(), parsed.personalShare(), parsed.debtorShares());
            return Optional.of(parsed);
        } catch (Exception ex) {
            log.warn("Groq parse failed, falling back to regex parser: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private String textOrNull(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        String s = node.asText("").trim();
        return s.isBlank() ? null : s;
    }

    private BigDecimal readDecimal(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        try {
            if (node.isNumber()) {
                return node.decimalValue();
            }
            String txt = node.asText("").trim().replace(",", ".");
            return txt.isBlank() ? null : new BigDecimal(txt);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
