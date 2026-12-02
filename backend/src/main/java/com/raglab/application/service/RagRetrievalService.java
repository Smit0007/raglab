package com.raglab.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.raglab.application.dto.*;
import com.raglab.application.service.citation.CitationResolver;
import com.raglab.application.service.citation.CitationVerifier;
import com.raglab.application.service.embedding.EmbeddingProvider;
import com.raglab.application.service.llm.GroundedPromptAssembler;
import com.raglab.application.service.llm.LlmClient;
import com.raglab.application.service.llm.LlmGenerationRequest;
import com.raglab.application.service.llm.LlmGenerationResponse;
import com.raglab.application.service.retrieval.HybridRetrievalOrchestrator;
import com.raglab.application.service.retrieval.ReciprocalRankFuser;
import com.raglab.domain.entity.DocumentEntity;
import com.raglab.domain.repository.DocumentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@Transactional(readOnly = true)
public class RagRetrievalService {

    private final VectorSearchService vectorSearchService;
    private final HybridRetrievalOrchestrator hybridRetrievalOrchestrator;
    private final DocumentRepository documentRepository;
    private final com.raglab.application.service.cache.RCacheService rCacheService;
    private final com.raglab.application.service.llm.CloudLlmGatewayService cloudLlmGatewayService;
    private final GroundedPromptAssembler promptAssembler;
    private final CitationResolver citationResolver;
    private final CitationVerifier citationVerifier;
    private final com.raglab.infrastructure.telemetry.RaglabTelemetryService telemetryService;
    private final com.raglab.application.service.retrieval.QueryTransformationService queryTransformationService;
    private final ReciprocalRankFuser reciprocalRankFuser;
    private final EmbeddingProvider embeddingProvider;
    private final ObjectMapper objectMapper;

    public RagRetrievalService(
            VectorSearchService vectorSearchService,
            HybridRetrievalOrchestrator hybridRetrievalOrchestrator,
            DocumentRepository documentRepository,
            com.raglab.application.service.cache.RCacheService rCacheService,
            com.raglab.application.service.llm.CloudLlmGatewayService cloudLlmGatewayService,
            GroundedPromptAssembler promptAssembler,
            CitationResolver citationResolver,
            CitationVerifier citationVerifier,
            com.raglab.infrastructure.telemetry.RaglabTelemetryService telemetryService,
            com.raglab.application.service.retrieval.QueryTransformationService queryTransformationService,
            ReciprocalRankFuser reciprocalRankFuser,
            ObjectMapper objectMapper) {
        this(
                vectorSearchService,
                hybridRetrievalOrchestrator,
                documentRepository,
                rCacheService,
                cloudLlmGatewayService,
                promptAssembler,
                citationResolver,
                citationVerifier,
                telemetryService,
                queryTransformationService,
                reciprocalRankFuser,
                null,
                objectMapper);
    }

    @Autowired
    public RagRetrievalService(
            VectorSearchService vectorSearchService,
            HybridRetrievalOrchestrator hybridRetrievalOrchestrator,
            DocumentRepository documentRepository,
            com.raglab.application.service.cache.RCacheService rCacheService,
            com.raglab.application.service.llm.CloudLlmGatewayService cloudLlmGatewayService,
            GroundedPromptAssembler promptAssembler,
            CitationResolver citationResolver,
            CitationVerifier citationVerifier,
            com.raglab.infrastructure.telemetry.RaglabTelemetryService telemetryService,
            com.raglab.application.service.retrieval.QueryTransformationService queryTransformationService,
            ReciprocalRankFuser reciprocalRankFuser,
            EmbeddingProvider embeddingProvider,
            ObjectMapper objectMapper) {
        this.vectorSearchService = vectorSearchService;
        this.hybridRetrievalOrchestrator = hybridRetrievalOrchestrator;
        this.documentRepository = documentRepository;
        this.rCacheService = rCacheService;
        this.cloudLlmGatewayService = cloudLlmGatewayService;
        this.promptAssembler = promptAssembler;
        this.citationResolver = citationResolver;
        this.citationVerifier = citationVerifier;
        this.telemetryService = telemetryService;
        this.queryTransformationService = queryTransformationService;
        this.reciprocalRankFuser = reciprocalRankFuser;
        this.embeddingProvider = embeddingProvider;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    public RetrievalQueryResponse executeQuery(RetrievalQueryRequest request) {
        if (request.tenantId() == null) {
            throw new IllegalArgumentException("tenantId is required");
        }
        if (request.query() == null || request.query().trim().isEmpty()) {
            throw new IllegalArgumentException("query cannot be empty");
        }

        long startTime = System.currentTimeMillis();

        String strategy = (request.retrievalStrategy() != null && !request.retrievalStrategy().isBlank())
                ? request.retrievalStrategy().trim().toUpperCase()
                : "VECTOR";
        String modelAlias = com.raglab.infrastructure.telemetry.RaglabTelemetryService.normalizeModel(request.model());
        String queryDigest = computeQueryDigest(request.query());
        int topK = (request.topK() != null && request.topK() > 0) ? request.topK() : 5;
        int minScoreInt = (int) Math.round((request.minScore() != null ? request.minScore() : 0.0) * 100);

        // Check cache if requested (defaults to true)
        boolean allowCache = request.useCache() == null || Boolean.TRUE.equals(request.useCache());

        java.util.OptionalLong genOpt = (allowCache && rCacheService != null && rCacheService.isAvailable())
                ? rCacheService.getTenantGeneration(request.tenantId())
                : java.util.OptionalLong.empty();

        String cacheKey = null;
        boolean cacheHit = false;
        if (allowCache && genOpt.isPresent() && rCacheService != null && rCacheService.isAvailable()) {
            long gen = genOpt.getAsLong();
            cacheKey = "rag:query:" + request.tenantId() + ":v" + gen + ":" + strategy + ":" + modelAlias + ":" + topK
                    + ":" + minScoreInt + ":" + queryDigest;
            Optional<String> cachedRaw = rCacheService.get(cacheKey);
            if (cachedRaw.isPresent()) {
                cacheHit = true;
                if (telemetryService != null) {
                    telemetryService.recordCacheAccess("query_cache", true);
                }

                String answer = cachedRaw.get();
                List<CitationResponse> cachedCitations = List.of();
                Map<String, Object> cachedMetrics = new LinkedHashMap<>();

                // Deserialize JSON cached payload or fallback to raw string answer
                try {
                    CachedQueryPayload payload = objectMapper.readValue(cachedRaw.get(), CachedQueryPayload.class);
                    answer = payload.answer();
                    cachedCitations = payload.citations();
                    if (payload.executionMetrics() != null) {
                        cachedMetrics.putAll(payload.executionMetrics());
                    }
                } catch (Exception ignored) {
                    // Legacy plain string cache entry
                    answer = cachedRaw.get();
                }

                Map<String, Object> metrics = new LinkedHashMap<>();
                metrics.put("cacheHit", true);
                metrics.put("retrievalLatencyMs", 0L);
                metrics.put("generationLatencyMs", 0L);
                metrics.put("totalLatencyMs", System.currentTimeMillis() - startTime);
                metrics.put("candidateCount", cachedCitations.isEmpty() ? 1 : cachedCitations.size());
                metrics.putAll(cachedMetrics);
                metrics.put("cacheHit", true);

                return new RetrievalQueryResponse(
                        UUID.randomUUID(),
                        answer,
                        cachedCitations,
                        metrics);
            } else if (telemetryService != null) {
                telemetryService.recordCacheAccess("query_cache", false);
            }
        }

        // 1. Retrieval execution based on configured strategy
        List<VectorSearchResult> searchResults;
        float[] queryVector = request.queryVector();

        if ("HYDE".equals(strategy)) {
            // Phase 18: HyDE (Hypothetical Document Embeddings)
            String hypoDoc = (queryTransformationService != null)
                    ? queryTransformationService.generateHypotheticalDocument(request.query(), request.model())
                    : request.query();
            float[] hypoVector = embedQuery(hypoDoc);
            searchResults = hybridRetrievalOrchestrator.retrieveDense(
                    request.tenantId(),
                    hypoVector,
                    request.topK(),
                    request.minScore(),
                    request.documentIds());
        } else if ("MULTI_QUERY".equals(strategy)) {
            // Phase 18: Multi-Query Expansion with Reciprocal Rank Fusion
            List<String> subQueries = (queryTransformationService != null)
                    ? queryTransformationService.expandMultiQuery(request.query(), request.model(), 3)
                    : List.of(request.query());
            List<List<VectorSearchResult>> rankings = new ArrayList<>();
            for (String subQ : subQueries) {
                float[] v = embedQuery(subQ);
                rankings.add(hybridRetrievalOrchestrator.retrieveDense(
                        request.tenantId(),
                        v,
                        request.topK() * 2,
                        request.minScore(),
                        request.documentIds()));
            }
            searchResults = (reciprocalRankFuser != null)
                    ? reciprocalRankFuser.fuse(rankings, request.topK(), 60)
                    : rankings.stream().flatMap(List::stream).limit(request.topK()).toList();
        } else if ("STEP_BACK".equals(strategy)) {
            // Phase 18: Step-back abstraction retrieval
            String stepBackQuery = (queryTransformationService != null)
                    ? queryTransformationService.generateStepBackQuery(request.query(), request.model())
                    : request.query();
            float[] sbVector = embedQuery(stepBackQuery);
            var stepBackResults = hybridRetrievalOrchestrator.retrieveDense(
                    request.tenantId(),
                    sbVector,
                    request.topK(),
                    request.minScore(),
                    request.documentIds());
            if (queryVector == null || queryVector.length == 0) {
                queryVector = embedQuery(request.query());
            }
            var specificResults = hybridRetrievalOrchestrator.retrieveDense(
                    request.tenantId(),
                    queryVector,
                    request.topK(),
                    request.minScore(),
                    request.documentIds());
            searchResults = (reciprocalRankFuser != null)
                    ? reciprocalRankFuser.fuse(List.of(specificResults, stepBackResults), request.topK(), 60)
                    : specificResults;
        } else if ("LEXICAL".equals(strategy)) {
            searchResults = hybridRetrievalOrchestrator.retrieveLexical(
                    request.tenantId(),
                    request.query(),
                    request.topK(),
                    request.documentIds());
        } else if ("HYBRID_RRF".equals(strategy) || "HYBRID".equals(strategy)) {
            if (queryVector == null || queryVector.length == 0) {
                queryVector = embedQuery(request.query());
            }
            searchResults = hybridRetrievalOrchestrator.retrieveHybrid(
                    request.tenantId(),
                    request.query(),
                    queryVector,
                    request.topK(),
                    request.minScore(),
                    request.documentIds());
        } else {
            // Default: DENSE / VECTOR (preserves exact legacy contract)
            if (queryVector == null || queryVector.length == 0) {
                queryVector = embedQuery(request.query());
            }
            searchResults = hybridRetrievalOrchestrator.retrieveDense(
                    request.tenantId(),
                    queryVector,
                    request.topK(),
                    request.minScore(),
                    request.documentIds());
        }

        long retrievalLatencyMs = System.currentTimeMillis() - startTime;
        if (telemetryService != null) {
            telemetryService.recordRetrieval(strategy, "SUCCESS", retrievalLatencyMs, searchResults.size());
        }

        // 2. Resolve document metadata for citations
        Map<UUID, String> docNameCache = new HashMap<>();
        for (VectorSearchResult result : searchResults) {
            docNameCache.computeIfAbsent(result.documentId(),
                    id -> documentRepository.findByIdAndTenantId(id, request.tenantId())
                            .map(DocumentEntity::getFilename)
                            .orElse("document_" + id.toString().substring(0, 8)));
        }

        String finalAnswer;
        List<CitationResponse> citations = new ArrayList<>();
        CitationVerifier.VerificationReport verificationReport = null;
        long generationLatencyMs = 0L;

        // 3. Grounded Answer Generation & Citation Resolution/Verification
        if (searchResults.isEmpty()) {
            finalAnswer = GroundedPromptAssembler.INSUFFICIENT_EVIDENCE_PHRASE;
        } else {
            long genStart = System.currentTimeMillis();
            String userPrompt = promptAssembler.buildUserPrompt(request.query(), searchResults);
            LlmGenerationRequest llmReq = new LlmGenerationRequest(
                    GroundedPromptAssembler.SYSTEM_PROMPT,
                    userPrompt,
                    request.model(),
                    request.temperature(),
                    512);

            LlmGenerationResponse llmResp = cloudLlmGatewayService.generate(llmReq);
            generationLatencyMs = System.currentTimeMillis() - genStart;
            if (telemetryService != null) {
                telemetryService.recordGeneration(
                        request.model(),
                        "SUCCESS",
                        generationLatencyMs,
                        llmResp.promptTokens(),
                        llmResp.completionTokens());
            }
            finalAnswer = llmResp.content() != null ? llmResp.content().trim() : "";

            if (finalAnswer.isBlank()
                    || finalAnswer.equalsIgnoreCase(GroundedPromptAssembler.INSUFFICIENT_EVIDENCE_PHRASE)) {
                finalAnswer = GroundedPromptAssembler.INSUFFICIENT_EVIDENCE_PHRASE;
            } else {
                // Resolve citations from answer text
                CitationResolver.ResolutionResult resolution = citationResolver.resolve(
                        finalAnswer,
                        searchResults,
                        docNameCache);

                // If the answer did not cite inline markers but context was found, fallback to
                // populating top citations
                if (resolution.validCitations().isEmpty() && resolution.outOfRangeIndices().isEmpty()) {
                    int cIdx = 1;
                    for (VectorSearchResult res : searchResults) {
                        String docName = docNameCache.get(res.documentId());
                        Integer page = (res.metadata() != null && res.metadata().get("page") instanceof Number n)
                                ? n.intValue()
                                : null;
                        String snip = res.content() != null
                                ? (res.content().length() > 200 ? res.content().substring(0, 200) + "..."
                                        : res.content())
                                : "";
                        citations.add(new CitationResponse(cIdx, res.chunkId(), res.documentId(), docName, page, snip,
                                res.score() != null ? res.score() : 0.0));
                        cIdx++;
                    }
                } else {
                    citations.addAll(resolution.validCitations());
                    // Run verification on claims
                    long verifyStart = System.currentTimeMillis();
                    verificationReport = citationVerifier.verify(finalAnswer, searchResults, resolution);
                    long verifyDuration = System.currentTimeMillis() - verifyStart;
                    if (telemetryService != null) {
                        telemetryService.recordCitationClaims(
                                verificationReport.claims().size(),
                                verificationReport.totalClaimsWithCitations());
                        telemetryService.recordCitationVerifications(
                                verificationReport.verifiedClaims(),
                                verificationReport.unverifiedClaims(),
                                verificationReport.outOfRangeCitations().size());
                        telemetryService.recordCitationVerificationDuration(verifyDuration, "SUCCESS");
                    }
                }
            }
        }

        long totalLatencyMs = System.currentTimeMillis() - startTime;

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("cacheHit", false);
        metrics.put("retrievalLatencyMs", retrievalLatencyMs);
        metrics.put("generationLatencyMs", generationLatencyMs);
        metrics.put("totalLatencyMs", totalLatencyMs);
        metrics.put("candidateCount", searchResults.size());
        if (verificationReport != null) {
            metrics.put("allClaimsGrounded", verificationReport.allClaimsGrounded());
            metrics.put("verifiedClaims", verificationReport.verifiedClaims());
            metrics.put("unverifiedClaims", verificationReport.unverifiedClaims());
            metrics.put("outOfRangeCitations", verificationReport.outOfRangeCitations());
        }

        if (allowCache && cacheKey != null && rCacheService != null && rCacheService.isAvailable()
                && !searchResults.isEmpty()) {
            try {
                CachedQueryPayload payload = new CachedQueryPayload(finalAnswer, citations, metrics);
                String serializedPayload = objectMapper.writeValueAsString(payload);
                rCacheService.put(cacheKey, serializedPayload, 300);
            } catch (Exception e) {
                rCacheService.put(cacheKey, finalAnswer, 300);
            }
        }

        return new RetrievalQueryResponse(
                UUID.randomUUID(),
                finalAnswer,
                citations,
                metrics);
    }

    private float[] embedQuery(String text) {
        if (embeddingProvider != null) {
            return embeddingProvider.generateQueryEmbedding(text);
        }
        return generatePseudoEmbedding(text, 768);
    }

    public static String computeQueryDigest(String query) {
        if (query == null)
            return "empty";
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(query.trim().toLowerCase().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(query.hashCode());
        }
    }

    /**
     * Deterministic, reproducible normalized embedding vector generation from text
     * for testing and standalone local execution.
     */
    public static float[] generatePseudoEmbedding(String text, int dimensions) {
        float[] vector = new float[dimensions];
        if (text == null || text.isEmpty()) {
            return vector;
        }

        // Use multiple hash seeds across text tokens to seed dimensions
        String[] tokens = text.toLowerCase().split("\\s+");
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            int hash = token.hashCode();
            int baseIdx = Math.abs(hash) % dimensions;
            vector[baseIdx] += 1.0f / (i + 1);

            int secondaryHash = (hash * 31 + 17) & 0x7FFFFFFF;
            int secIdx = secondaryHash % dimensions;
            vector[secIdx] += 0.5f / (i + 1);
        }

        // Normalize to unit length
        double norm = 0.0;
        for (float v : vector) {
            norm += v * v;
        }
        if (norm > 0.0) {
            float sqrtNorm = (float) Math.sqrt(norm);
            for (int i = 0; i < dimensions; i++) {
                vector[i] /= sqrtNorm;
            }
        } else {
            vector[0] = 1.0f;
        }

        return vector;
    }
}
