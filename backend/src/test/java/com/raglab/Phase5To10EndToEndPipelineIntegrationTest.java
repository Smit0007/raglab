package com.raglab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.raglab.application.dto.DocumentUploadResponse;
import com.raglab.application.dto.RetrievalQueryRequest;
import com.raglab.application.dto.RetrievalQueryResponse;
import com.raglab.application.service.RagRetrievalService;
import com.raglab.application.service.ingestion.DocumentIngestionService;
import com.raglab.application.service.ingestion.IngestionOutboxRelay;
import com.raglab.domain.entity.DocumentChunkEntity;
import com.raglab.domain.entity.DocumentEntity;
import com.raglab.domain.entity.IngestionOutboxEntity;
import com.raglab.domain.entity.TenantEntity;
import com.raglab.domain.repository.DocumentChunkRepository;
import com.raglab.domain.repository.DocumentRepository;
import com.raglab.domain.repository.IngestionOutboxRepository;
import com.raglab.domain.repository.TenantRepository;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("kafka-test")
@TestPropertySource(locations = "classpath:application-kafka-test.properties")
class Phase5To10EndToEndPipelineIntegrationTest {

    @BeforeEach
    void verifyKafkaBrokerRunning() {
        boolean kafkaUp = false;
        try (Socket socket = new Socket("localhost", 9092)) {
            kafkaUp = true;
        } catch (Exception ignored) {
        }
        Assumptions.assumeTrue(kafkaUp, "Kafka broker is not listening on localhost:9092; skipping live Kafka end-to-end integration test");
    }

    @Autowired
    private DocumentIngestionService ingestionService;

    @Autowired
    private IngestionOutboxRelay outboxRelay;

    @Autowired
    private IngestionOutboxRepository outboxRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentChunkRepository documentChunkRepository;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private RagRetrievalService ragRetrievalService;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @DisplayName("End-to-End Pipeline: Submit Document -> Transactional Outbox -> Kafka Relay -> Persist Chunks -> Vector Retrieval")
    void testEndToEndAsyncIngestionAndRetrievalPipeline() throws Exception {
        // 1. Create a dedicated test tenant
        TenantEntity tenant = tenantRepository.save(new TenantEntity("E2E Ingestion Tenant", UUID.randomUUID().toString()));
        UUID tenantId = tenant.getId();

        // 2. Prepare unique document payload
        String uniqueDocToken = "E2E-DISTRIBUTED-" + UUID.randomUUID();
        String fileContent = "Distributed async document ingestion pipeline test.\n"
            + "Payload identifier: " + uniqueDocToken + ".\n"
            + "This document verifies Phase 5 to Phase 10 integration from Spring Boot API to Kafka outbox and pgvector retrieval.\n";

        MockMultipartFile file = new MockMultipartFile(
            "file",
            "e2e_pipeline_test.txt",
            "text/plain",
            fileContent.getBytes(StandardCharsets.UTF_8)
        );

        // 3. Step 1: Submit document through Ingestion Service
        DocumentUploadResponse uploadResponse = ingestionService.ingestDocument(tenantId, file);
        assertNotNull(uploadResponse);
        UUID documentId = uploadResponse.documentId();
        assertNotNull(documentId);

        // 4. Step 2: Confirm a durable job and transactional outbox record is created
        Optional<DocumentEntity> docOpt = documentRepository.findById(documentId);
        assertTrue(docOpt.isPresent());
        DocumentEntity docEntity = docOpt.get();
        assertEquals(tenantId, docEntity.getTenantId());
        assertEquals("COMPLETED", docEntity.getStatus());

        List<IngestionOutboxEntity> pendingEvents = outboxRepository.findByTenantIdAndPublishedFalseOrderByCreatedAtAsc(tenantId);
        assertFalse(pendingEvents.isEmpty(), "Outbox record must exist before relay");
        IngestionOutboxEntity outboxRecord = pendingEvents.stream()
            .filter(e -> "DOCUMENT_INGESTED".equals(e.getEventType()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Expected DOCUMENT_INGESTED event for tenant"));
        assertEquals("DOCUMENT_INGESTED", outboxRecord.getEventType());
        assertFalse(outboxRecord.isPublished());

        // 5. Step 3: Trigger Outbox Relay to publish to Kafka
        outboxRelay.relayUnpublishedEvents();

        // Verify outbox state updated to published = true
        IngestionOutboxEntity updatedRecord = outboxRepository.findById(outboxRecord.getId()).orElseThrow();
        assertTrue(updatedRecord.isPublished(), "Outbox record must be marked published after relay");

        // 6. Step 4: Verify Kafka received the message on topic `raglab.document.ingestion.v1`
        Properties kafkaProps = new Properties();
        kafkaProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9092");
        kafkaProps.put(ConsumerConfig.GROUP_ID_CONFIG, "e2e-audit-verifier-" + UUID.randomUUID());
        kafkaProps.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        kafkaProps.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        kafkaProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        boolean kafkaMessageFound = false;
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(kafkaProps)) {
            consumer.subscribe(Collections.singletonList("raglab.document.ingestion.v1"));
            long deadline = System.currentTimeMillis() + 10000;
            while (System.currentTimeMillis() < deadline && !kafkaMessageFound) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(1000));
                for (ConsumerRecord<String, String> rec : records) {
                    if (tenantId.toString().equals(rec.key()) && rec.value().contains(documentId.toString())) {
                        kafkaMessageFound = true;
                        assertTrue(rec.value().contains(uniqueDocToken), "Kafka payload must contain source text token");
                        break;
                    }
                }
            }
        }
        assertTrue(kafkaMessageFound, "Kafka topic must have received the document ingestion event");

        // 7. Step 5: Verify chunks & vectors persisted in PostgreSQL
        List<DocumentChunkEntity> persistedChunks = documentChunkRepository.findAllByTenantIdAndDocumentId(tenantId, documentId);
        assertFalse(persistedChunks.isEmpty(), "Document chunks must be persisted in PostgreSQL");
        for (DocumentChunkEntity chunk : persistedChunks) {
            assertEquals(tenantId, chunk.getTenantId());
            assertEquals(documentId, chunk.getDocumentId());
            assertNotNull(chunk.getEmbedding(), "Vector embedding must be populated");
        }

        // 8. Step 6: Query document through existing Retrieval Service API
        RetrievalQueryRequest queryRequest = new RetrievalQueryRequest(
            tenantId,
            uniqueDocToken,
            null,
            "VECTOR",
            3,
            0.0,
            null,
            null,
            null,
            true
        );

        RetrievalQueryResponse queryResponse = ragRetrievalService.executeQuery(queryRequest);
        assertNotNull(queryResponse);
        assertFalse(queryResponse.citations().isEmpty(), "Retrieval query must return citations from the ingested document");
        assertEquals(documentId, queryResponse.citations().get(0).documentId());
        assertTrue(queryResponse.answer().contains(uniqueDocToken) || queryResponse.citations().get(0).snippet().contains(uniqueDocToken),
            "Returned evidence must match uploaded unique document token");

        // 9. Step 7: Verify tenant isolation (another tenant cannot query this document)
        UUID otherTenantId = UUID.randomUUID();
        RetrievalQueryRequest unauthorizedRequest = new RetrievalQueryRequest(
            otherTenantId,
            uniqueDocToken,
            null,
            "VECTOR",
            3,
            0.0,
            null,
            null,
            null,
            false
        );
        RetrievalQueryResponse unauthorizedResponse = ragRetrievalService.executeQuery(unauthorizedRequest);
        assertTrue(unauthorizedResponse.citations().isEmpty(), "Other tenant must not retrieve evidence across tenant boundaries");
    }
}
