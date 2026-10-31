package com.raglab.application.service.ingestion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.raglab.application.dto.DocumentIngestionJobMessage;
import com.raglab.domain.entity.DocumentEntity;
import com.raglab.domain.repository.DocumentRepository;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Spring Boot Kafka consumer listening on `raglab.document.ingestion.v1`.
 * Manages manual offset acknowledgment, tenant integrity validation, and dead-letter handling.
 */
@Service
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "raglab.kafka.enabled", havingValue = "true", matchIfMissing = false)
public class DocumentIngestionKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionKafkaConsumer.class);
    public static final String TOPIC_INGESTION_DLQ = "raglab.ingestion.dlq.v1";

    private final ObjectMapper objectMapper;
    private final DocumentRepository documentRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    public DocumentIngestionKafkaConsumer(
        ObjectMapper objectMapper,
        DocumentRepository documentRepository,
        org.springframework.beans.factory.ObjectProvider<KafkaTemplate<String, Object>> kafkaTemplateProvider
    ) {
        this.objectMapper = objectMapper;
        this.documentRepository = documentRepository;
        this.kafkaTemplate = kafkaTemplateProvider.getIfAvailable();
    }

    @KafkaListener(
        topics = "raglab.document.ingestion.v1",
        groupId = "raglab-ingestion-orchestrator",
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void consumeIngestionJob(ConsumerRecord<String, String> record, Acknowledgment ack) {
        String correlationId = record.key();
        log.info("Received ingestion job from Kafka: correlationId={}, partition={}, offset={}",
            correlationId, record.partition(), record.offset());

        try {
            DocumentIngestionJobMessage msg = objectMapper.readValue(record.value(), DocumentIngestionJobMessage.class);
            log.info("Processing async ingestion job {} for document {} (tenant={})",
                msg.jobId(), msg.documentId(), msg.tenantId());

            if (msg.documentId() == null || msg.tenantId() == null) {
                routeToDeadLetterQueue(record, "MISSING_MANDATORY_FIELDS");
                if (ack != null) ack.acknowledge();
                return;
            }

            // Bidirectional validation: Ensure document exists and belongs to the exact asserted tenant
            Optional<DocumentEntity> docOpt = documentRepository.findByIdAndTenantId(msg.documentId(), msg.tenantId());
            if (docOpt.isEmpty()) {
                log.warn("SECURITY_ALERT: Ingestion message tenant mismatch or document not found: msgTenant={}, docId={}",
                    msg.tenantId(), msg.documentId());
                routeToDeadLetterQueue(record, "TENANT_INTEGRITY_MISMATCH");
                if (ack != null) ack.acknowledge();
                return;
            }

            DocumentEntity doc = docOpt.get();
            if ("PENDING".equals(doc.getStatus()) || "EXTRACTING".equals(doc.getStatus())) {
                doc.setStatus("PROCESSING");
                documentRepository.save(doc);
                log.info("Transitioned document {} status to PROCESSING upon Kafka event reception", doc.getId());
            }

            // Acknowledge offset
            if (ack != null) {
                ack.acknowledge();
            }
        } catch (Exception e) {
            log.error("Error processing message from topic {}: {}", record.topic(), e.getMessage());
            routeToDeadLetterQueue(record, "PROCESSING_ERROR: " + e.getMessage());
            // Acknowledge to prevent infinite poison pill loop if payload is malformed
            if (ack != null) {
                ack.acknowledge();
            }
        }
    }

    private void routeToDeadLetterQueue(ConsumerRecord<String, String> record, String reason) {
        log.warn("Routing ingestion message key={} offset={} to DLQ topic {}: reason={}",
            record.key(), record.offset(), TOPIC_INGESTION_DLQ, reason);
        if (kafkaTemplate != null) {
            try {
                kafkaTemplate.send(TOPIC_INGESTION_DLQ, record.key(), record.value());
            } catch (Exception ex) {
                log.error("Failed to forward message to DLQ topic {}: {}", TOPIC_INGESTION_DLQ, ex.getMessage());
            }
        }
    }
}
