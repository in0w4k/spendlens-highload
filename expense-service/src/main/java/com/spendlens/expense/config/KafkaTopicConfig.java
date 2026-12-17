package com.spendlens.expense.config;

import com.spendlens.events.KafkaTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

    @Bean
    public NewTopic expensesTopic() {
        return TopicBuilder.name(KafkaTopics.EXPENSES).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic budgetAlertsTopic() {
        return TopicBuilder.name(KafkaTopics.BUDGET_ALERTS).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic remindersTopic() {
        return TopicBuilder.name(KafkaTopics.REMINDERS).partitions(3).replicas(1).build();
    }
}
