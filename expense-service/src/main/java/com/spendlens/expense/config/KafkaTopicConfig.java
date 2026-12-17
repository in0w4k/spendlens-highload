package com.spendlens.expense.config;

import com.spendlens.events.KafkaTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

    private final int partitions;
    private final int replicas;
    private final int minInsyncReplicas;

    public KafkaTopicConfig(
            @Value("${spendlens.kafka.topic-partitions:3}") int partitions,
            @Value("${spendlens.kafka.topic-replicas:0}") int replicas,
            @Value("${spendlens.kafka.min-insync-replicas:0}") int minInsyncReplicas
    ) {
        this.partitions = partitions;
        this.replicas = replicas;
        this.minInsyncReplicas = minInsyncReplicas;
    }

    @Bean
    public NewTopic expensesTopic() {
        return buildTopic(KafkaTopics.EXPENSES);
    }

    @Bean
    public NewTopic budgetAlertsTopic() {
        return buildTopic(KafkaTopics.BUDGET_ALERTS);
    }

    @Bean
    public NewTopic remindersTopic() {
        return buildTopic(KafkaTopics.REMINDERS);
    }

    @Bean
    public NewTopic expensesDltTopic() {
        return buildTopic(KafkaTopics.EXPENSES_DLT);
    }

    @Bean
    public NewTopic budgetAlertsDltTopic() {
        return buildTopic(KafkaTopics.BUDGET_ALERTS_DLT);
    }

    @Bean
    public NewTopic remindersDltTopic() {
        return buildTopic(KafkaTopics.REMINDERS_DLT);
    }

    private NewTopic buildTopic(String name) {
        TopicBuilder builder = TopicBuilder.name(name).partitions(partitions);
        if (replicas > 0) {
            builder.replicas(replicas);
        }
        if (minInsyncReplicas > 0) {
            builder.config("min.insync.replicas", String.valueOf(minInsyncReplicas));
        }
        return builder.build();
    }
}
