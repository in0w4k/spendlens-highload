package com.spendlens.events;

public final class KafkaTopics {

    public static final String EXPENSES = "expenses";
    public static final String BUDGET_ALERTS = "budget-alerts";
    public static final String REMINDERS = "reminders";

    public static final String EXPENSES_DLT = "expenses.DLT";
    public static final String BUDGET_ALERTS_DLT = "budget-alerts.DLT";
    public static final String REMINDERS_DLT = "reminders.DLT";

    private KafkaTopics() {
    }
}
