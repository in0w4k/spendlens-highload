package com.spendlens.expense.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExpenseTextParserTest {

    private final ExpenseTextParser parser = new ExpenseTextParser();

    @Test
    void parsesCoffeeReceipt() {
        ExpenseTextParser.ParsedExpense parsed = parser.parse("кофе Старбакс 1800");
        assertEquals(new BigDecimal("1800"), parsed.amount());
        assertEquals("KZT", parsed.currency());
        assertEquals("FOOD", parsed.category());
        assertEquals("Starbucks", parsed.merchant());
        assertTrue(parsed.sharedWith().isEmpty());
    }

    @Test
    void parsesSpotifySubscription() {
        ExpenseTextParser.ParsedExpense parsed = parser.parse("Spotify 1990");
        assertEquals(new BigDecimal("1990"), parsed.amount());
        assertEquals("SUBSCRIPTION", parsed.category());
        assertEquals("Spotify", parsed.merchant());
    }

    @Test
    void parsesSharedPizzaWithFriends() {
        ExpenseTextParser.ParsedExpense parsed = parser.parse("пицца на троих 12000, Амир и Даня");
        assertEquals(new BigDecimal("12000"), parsed.amount());
        assertEquals("FOOD", parsed.category());
        assertEquals(List.of("Амир", "Даня"), parsed.sharedWith());
    }

    @Test
    void parsesYandexMusicWithParenthesesAndExcludesSelf() {
        ExpenseTextParser.ParsedExpense parsed = parser.parse("Яндекс Музыка 3500 (Я, Мама, Райымбек)");
        assertEquals(new BigDecimal("3500"), parsed.amount());
        assertEquals("SUBSCRIPTION", parsed.category());
        assertEquals("Яндекс Музыка", parsed.merchant());
        assertEquals(List.of("Мама", "Райымбек"), parsed.sharedWith());
    }
}
