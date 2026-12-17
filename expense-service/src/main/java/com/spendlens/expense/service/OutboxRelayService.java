package com.spendlens.expense.service;

import com.spendlens.expense.dto.OutboxStatusResponse;
import com.spendlens.expense.entity.OutboxEvent;
import com.spendlens.expense.repository.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
public class OutboxRelayService {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayService.class);
    private static final int BATCH_SIZE = 50;

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;

    public OutboxRelayService(
            OutboxEventRepository outboxEventRepository,
            KafkaTemplate<String, String> kafkaTemplate
    ) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
    }

    @Scheduled(fixedDelay = 250)
    @Transactional
    public void publishPendingEvents() {
        List<OutboxEvent> batch = outboxEventRepository.claimPendingBatch(BATCH_SIZE);
        if (batch.isEmpty()) {
            return;
        }
        for (OutboxEvent event : batch) {
            try {
                kafkaTemplate.send(event.getTopic(), event.getPartitionKey(), event.getPayload())
                        .get(5, TimeUnit.SECONDS);
                event.setStatus("PUBLISHED");
                event.setPublishedAt(Instant.now());
                outboxEventRepository.save(event);
                log.debug("Published outbox event id={} type={} topic={}",
                        event.getId(), event.getEventType(), event.getTopic());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                log.warn("Outbox relay interrupted while publishing event id={}", event.getId());
                break;
            } catch (Exception ex) {
                log.warn("Outbox relay failed for event id={}, keeping PENDING: {}",
                        event.getId(), ex.getMessage());
                break;
            }
        }
    }

    public OutboxStatusResponse getStatus() {
        long pending = outboxEventRepository.countByStatus("PENDING");
        long published = outboxEventRepository.countByStatus("PUBLISHED");
        List<OutboxStatusResponse.OutboxItemSummary> recent = outboxEventRepository.findTop20ByOrderByCreatedAtDesc()
                .stream()
                .map(e -> new OutboxStatusResponse.OutboxItemSummary(
                        e.getId(),
                        e.getAggregateId(),
                        e.getTopic(),
                        e.getEventType(),
                        e.getStatus(),
                        e.getCreatedAt(),
                        e.getPublishedAt()
                ))
                .toList();
        return new OutboxStatusResponse(pending, published, recent);
    }
}
