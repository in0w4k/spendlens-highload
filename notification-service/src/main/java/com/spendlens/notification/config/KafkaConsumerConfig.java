package com.spendlens.notification.config;

import com.spendlens.events.KafkaTopics;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

@Configuration
public class KafkaConsumerConfig {

    @Bean
    public CommonErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, ex) -> new TopicPartition(dltFor(record.topic()), record.partition())
        );
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(3);
        backOff.setInitialInterval(500L);
        backOff.setMultiplier(2.0);
        backOff.setMaxInterval(4000L);
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        return handler;
    }

    private static String dltFor(String sourceTopic) {
        if (KafkaTopics.BUDGET_ALERTS.equals(sourceTopic)) {
            return KafkaTopics.BUDGET_ALERTS_DLT;
        }
        if (KafkaTopics.REMINDERS.equals(sourceTopic)) {
            return KafkaTopics.REMINDERS_DLT;
        }
        return sourceTopic + ".DLT";
    }
}
