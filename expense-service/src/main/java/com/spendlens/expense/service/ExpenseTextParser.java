package com.spendlens.expense.service;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class ExpenseTextParser {

    private static final Pattern AMOUNT_PATTERN = Pattern.compile("(\\d+(?:[\\s.,]\\d{1,3})*)");
    private static final Pattern PARENS_PATTERN = Pattern.compile("\\(([^)]+)\\)");
    private static final Pattern SHARED_MARKER = Pattern.compile("(?:,|shared:|друзья:|с\\s+)(.+)$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Set<String> SELF_TOKENS = Set.of("я", "me", "i", "myself");

    private static final Map<String, String> KNOWN_MERCHANTS = Map.ofEntries(
            Map.entry("spotify", "Spotify"),
            Map.entry("netflix", "Netflix"),
            Map.entry("youtube", "YouTube Premium"),
            Map.entry("яндекс плюс", "Яндекс Плюс"),
            Map.entry("yandex plus", "Yandex Plus"),
            Map.entry("яндекс музыка", "Яндекс Музыка"),
            Map.entry("yandex music", "Yandex Music"),
            Map.entry("icloud", "iCloud"),
            Map.entry("chatgpt", "ChatGPT"),
            Map.entry("telegram premium", "Telegram Premium"),
            Map.entry("apple music", "Apple Music"),
            Map.entry("kinopoisk", "Kinopoisk"),
            Map.entry("кинопоиск", "Kinopoisk"),
            Map.entry("старбакс", "Starbucks"),
            Map.entry("starbucks", "Starbucks"),
            Map.entry("яндекс такси", "Yandex Taxi"),
            Map.entry("uber", "Uber"),
            Map.entry("indriver", "inDrive"),
            Map.entry("wolt", "Wolt"),
            Map.entry("glovo", "Glovo"),
            Map.entry("magnum", "Magnum")
    );

    private static final List<String> SUBSCRIPTION_KEYWORDS = List.of(
            "spotify", "netflix", "youtube", "яндекс плюс", "yandex plus", "яндекс музыка", "yandex music",
            "icloud", "chatgpt", "telegram premium", "apple music", "kinopoisk", "кинопоиск",
            "подписка", "subscription", "discord", "vk music"
    );

    private static final List<String> FOOD_KEYWORDS = List.of(
            "кофе", "coffee", "пицца", "pizza", "суши", "sushi", "ужин", "обед", "завтрак",
            "еда", "food", "wolt", "glovo", "старбакс", "starbucks", "бургер", "кафе"
    );

    private static final List<String> SHOPPING_KEYWORDS = List.of(
            "магазин", "супермаркет", "продукты", "magnum", "small", "shop", "market", "одежда"
    );

    private static final List<String> TRANSPORT_KEYWORDS = List.of(
            "такси", "taxi", "яндекс такси", "uber", "indrive", "автобус", "метро", "бензин", "fuel"
    );

    private static final List<String> ENTERTAINMENT_KEYWORDS = List.of(
            "кино", "cinema", "билет", "ticket", "концерт", "боулинг", "steam", "игры", "game"
    );

    public record ParsedExpense(
            BigDecimal amount,
            String currency,
            String category,
            String merchant,
            String description,
            List<String> sharedWith,
            BigDecimal personalShare,
            Map<String, BigDecimal> debtorShares
    ) {
    }

    public ParsedExpense parse(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            throw new IllegalArgumentException("Either rawText or amount must be provided");
        }
        String trimmed = rawText.trim();
        BigDecimal amount = extractAmount(trimmed);
        String currency = detectCurrency(trimmed);
        List<String> sharedWith = extractSharedWith(trimmed);
        String merchant = extractMerchant(trimmed);
        String category = detectCategory(trimmed);

        int participants = 1 + sharedWith.size();
        BigDecimal eachShare = amount.divide(BigDecimal.valueOf(participants), 2, RoundingMode.HALF_UP);
        Map<String, BigDecimal> debtorShares = new LinkedHashMap<>();
        for (String friend : sharedWith) {
            debtorShares.put(friend, eachShare);
        }

        return new ParsedExpense(amount, currency, category, merchant, trimmed, sharedWith, eachShare, debtorShares);
    }

    private BigDecimal extractAmount(String text) {
        Matcher matcher = AMOUNT_PATTERN.matcher(text);
        BigDecimal best = null;
        while (matcher.find()) {
            String normalized = matcher.group(1).replaceAll("\\s+", "").replace(",", ".");
            try {
                BigDecimal candidate = new BigDecimal(normalized);
                if (best == null || candidate.compareTo(best) > 0) {
                    best = candidate;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (best == null || best.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Could not extract positive amount from rawText: " + text);
        }
        return best;
    }

    private String detectCurrency(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("usd") || lower.contains("$")) {
            return "USD";
        }
        if (lower.contains("eur") || lower.contains("€")) {
            return "EUR";
        }
        if (lower.contains("rub") || lower.contains("₽")) {
            return "RUB";
        }
        return "KZT";
    }

    private List<String> extractSharedWith(String text) {
        Matcher parens = PARENS_PATTERN.matcher(text);
        if (parens.find()) {
            return splitNames(parens.group(1));
        }

        String tail = text;
        Matcher amountMatcher = AMOUNT_PATTERN.matcher(text);
        if (amountMatcher.find()) {
            tail = text.substring(amountMatcher.end());
        }
        Matcher marker = SHARED_MARKER.matcher(tail);
        if (!marker.find()) {
            return List.of();
        }
        return splitNames(marker.group(1));
    }

    private List<String> splitNames(String namesPart) {
        if (namesPart == null || namesPart.isBlank()) {
            return List.of();
        }
        String[] tokens = namesPart.split("(?:,|\\s+и\\s+|\\s+and\\s+)");
        List<String> result = new ArrayList<>();
        for (String token : tokens) {
            String cleaned = token.replaceAll("[^\\p{L}\\p{N}_-]", " ").trim();
            if (!cleaned.isBlank()
                    && cleaned.length() <= 40
                    && !SELF_TOKENS.contains(cleaned.toLowerCase(Locale.ROOT))) {
                result.add(capitalize(cleaned));
            }
        }
        return result;
    }

    private String extractMerchant(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> entry : KNOWN_MERCHANTS.entrySet()) {
            if (lower.contains(entry.getKey())) {
                return entry.getValue();
            }
        }
        String withoutNumbers = text.replaceAll("\\([^)]*\\)", " ")
                .replaceAll("\\d+(?:[\\s.,]\\d{1,3})*", " ")
                .replaceAll("(?i)\\b(чек|kzt|тг|тенге|usd|eur|на двоих|на троих|на четверых)\\b", " ")
                .trim();
        String[] words = withoutNumbers.split("[,\\s]+");
        for (String w : words) {
            String clean = w.replaceAll("[^\\p{L}\\p{N}-]", "").trim();
            if (clean.length() >= 2) {
                return capitalize(clean);
            }
        }
        return "General";
    }

    private String detectCategory(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (containsAny(lower, SUBSCRIPTION_KEYWORDS)) {
            return "SUBSCRIPTION";
        }
        if (containsAny(lower, TRANSPORT_KEYWORDS)) {
            return "TRANSPORT";
        }
        if (containsAny(lower, SHOPPING_KEYWORDS)) {
            return "SHOPPING";
        }
        if (containsAny(lower, FOOD_KEYWORDS)) {
            return "FOOD";
        }
        if (containsAny(lower, ENTERTAINMENT_KEYWORDS)) {
            return "ENTERTAINMENT";
        }
        return "OTHER";
    }

    private boolean containsAny(String haystack, List<String> keywords) {
        for (String kw : keywords) {
            if (haystack.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private String capitalize(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        return value.substring(0, 1).toUpperCase(Locale.ROOT) + value.substring(1);
    }
}
