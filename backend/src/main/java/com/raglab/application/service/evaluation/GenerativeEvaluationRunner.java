package com.raglab.application.service.evaluation;

import com.raglab.application.dto.*;
import com.raglab.application.service.RagRetrievalService;
import com.raglab.domain.entity.*;
import com.raglab.domain.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Orchestrates offline generative evaluation against Golden QA datasets.
 * Computes Context Relevance, Answer Relevance, and Faithfulness / Groundedness,
 * and persists results and summaries to experiment_runs and evaluation_results.
 *
 * NOTE: Long-running LLM and retrieval calls run outside database transactions.
 * Database operations use EvaluationPersistenceService with bounded transaction boundaries.
 */
@Service
public class GenerativeEvaluationRunner {

    private static final Logger log = LoggerFactory.getLogger(GenerativeEvaluationRunner.class);

    private final RagRetrievalService ragRetrievalService;
    private final ContextRelevanceEvaluator contextRelevanceEvaluator;
    private final AnswerRelevanceEvaluator answerRelevanceEvaluator;
    private final FaithfulnessEvaluator faithfulnessEvaluator;
    private final GoldenDatasetService goldenDatasetService;
    private final EvaluationPersistenceService persistenceService;
    private final EvaluatorLlmProvider evaluatorLlmProvider;
    private final DocumentRepository documentRepository;
    private final DocumentChunkRepository documentChunkRepository;
    private final com.raglab.infrastructure.telemetry.RaglabTelemetryService telemetryService;

    public GenerativeEvaluationRunner(
        RagRetrievalService ragRetrievalService,
        ContextRelevanceEvaluator contextRelevanceEvaluator,
        AnswerRelevanceEvaluator answerRelevanceEvaluator,
        FaithfulnessEvaluator faithfulnessEvaluator,
        GoldenDatasetService goldenDatasetService,
        EvaluationPersistenceService persistenceService,
        EvaluatorLlmProvider evaluatorLlmProvider,
        DocumentRepository documentRepository,
        DocumentChunkRepository documentChunkRepository,
        com.raglab.infrastructure.telemetry.RaglabTelemetryService telemetryService
    ) {
        this.ragRetrievalService = ragRetrievalService;
        this.contextRelevanceEvaluator = contextRelevanceEvaluator;
        this.answerRelevanceEvaluator = answerRelevanceEvaluator;
        this.faithfulnessEvaluator = faithfulnessEvaluator;
        this.goldenDatasetService = goldenDatasetService;
        this.persistenceService = persistenceService;
        this.evaluatorLlmProvider = evaluatorLlmProvider;
        this.documentRepository = documentRepository;
        this.documentChunkRepository = documentChunkRepository;
        this.telemetryService = telemetryService;
    }

    public GenerativeEvaluationRunResponse runEvaluation(UUID tenantId, GenerativeEvaluationRunRequest request) {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId is required");
        }

        String datasetId = request.datasetId();
        int datasetVersion = request.datasetVersion();

        // 1. Resolve Evaluator LLM Client (Explicit opt-in required for mock fallback; throws if Ollama unavailable & mock disabled)
        EvaluatorLlmProvider.EvaluatorClientSelection clientSelection =
            evaluatorLlmProvider.resolveClient(request.allowMockEvaluator());

        // 2. Ensure dataset exists or populate if custom cases provided, otherwise initialize default golden corpus
        List<GoldenQaCaseEntity> qaCases = ensureDatasetAndCases(tenantId, request);
        if (qaCases.isEmpty()) {
            throw new IllegalStateException("Golden QA dataset " + datasetId + " v" + datasetVersion + " contains no test cases.");
        }

        // 3. Create Experiment & ExperimentRun in short transaction
        EvaluationPersistenceService.InitializedExperiment init = persistenceService.initializeExperimentAndRun(
            tenantId,
            datasetId,
            datasetVersion,
            request.retrievalStrategy(),
            request.llmModel(),
            request.topK(),
            clientSelection.providerName(),
            clientSelection.isMock()
        );

        ExperimentEntity experiment = init.experiment();
        ExperimentRunEntity run = init.run();

        // 4. Mark dataset immutable once an experiment run begins
        goldenDatasetService.markImmutable(tenantId, datasetId, datasetVersion);

        // 5. Iterate over QA cases without holding database transactions open during LLM calls
        List<Double> contextScores = new ArrayList<>();
        List<Double> answerScores = new ArrayList<>();
        List<Double> faithfulnessScores = new ArrayList<>();
        List<Long> latenciesMs = new ArrayList<>();
        List<GenerativeEvaluationRunResponse.CaseEvaluationDetail> caseDetails = new ArrayList<>();

        int completedCases = 0;
        int failedCases = 0;

        for (GoldenQaCaseEntity qaCase : qaCases) {
            long caseStart = System.currentTimeMillis();
            try {
                // Execute RAG Retrieval & Generation pipeline (outside DB transaction)
                RetrievalQueryRequest queryReq = new RetrievalQueryRequest(
                    tenantId,
                    qaCase.getQuestion(),
                    null,
                    request.retrievalStrategy(),
                    request.topK(),
                    0.0,
                    null,
                    request.llmModel(),
                    0.0,
                    true
                );

                RetrievalQueryResponse pipelineResponse = ragRetrievalService.executeQuery(queryReq);
                long caseDuration = System.currentTimeMillis() - caseStart;
                latenciesMs.add(caseDuration);

                // Convert citations back to search results for evaluator context
                List<VectorSearchResult> contextChunks = pipelineResponse.citations().stream()
                    .map(c -> new VectorSearchResult(
                        c.chunkId(),
                        c.documentId(),
                        tenantId,
                        0,
                        c.snippet(),
                        c.snippet() != null ? c.snippet().split("\\s+").length : 0,
                        Map.of(),
                        c.score()
                    ))
                    .toList();

                // Metric 1: Context Relevance
                MetricEvaluationResult contextEval = contextRelevanceEvaluator.evaluate(
                    qaCase.getQuestion(), contextChunks, clientSelection.client());
                // Metric 2: Answer Relevance
                MetricEvaluationResult answerEval = answerRelevanceEvaluator.evaluate(
                    qaCase.getQuestion(), pipelineResponse.answer(), qaCase.getGroundTruth(), clientSelection.client());
                // Metric 3: Faithfulness / Groundedness
                MetricEvaluationResult faithEval = faithfulnessEvaluator.evaluate(
                    qaCase.getQuestion(), pipelineResponse.answer(), contextChunks, clientSelection.client());

                // Exclude failed metric evaluations from aggregate scores
                if (contextEval.success()) {
                    contextScores.add(contextEval.score());
                }
                if (answerEval.success()) {
                    answerScores.add(answerEval.score());
                }
                if (faithEval.success()) {
                    faithfulnessScores.add(faithEval.score());
                }

                // Assemble breakdown details & rationales
                Map<String, Object> breakdown = new LinkedHashMap<>();
                breakdown.put("contextRelevanceSuccess", contextEval.success());
                breakdown.put("contextRelevanceRationale", contextEval.rationale());
                breakdown.put("answerRelevanceSuccess", answerEval.success());
                breakdown.put("answerRelevanceRationale", answerEval.rationale());
                breakdown.put("faithfulnessSuccess", faithEval.success());
                breakdown.put("faithfulnessRationale", faithEval.rationale());
                breakdown.put("contextDetails", contextEval.details());
                breakdown.put("answerDetails", answerEval.details());
                breakdown.put("faithfulnessDetails", faithEval.details());
                breakdown.put("executionMetrics", pipelineResponse.executionMetrics());

                List<UUID> retrievedChunkIds = contextChunks.stream().map(VectorSearchResult::chunkId).toList();
                UUID[] chunkArray = retrievedChunkIds.toArray(new UUID[0]);

                EvaluationResultEntity resultEntity = new EvaluationResultEntity(
                    run.getId(),
                    qaCase.getQuestion(),
                    qaCase.getGroundTruth(),
                    chunkArray,
                    pipelineResponse.answer(),
                    contextEval.score(),
                    faithEval.score(),
                    answerEval.score(),
                    caseDuration
                );
                resultEntity.setCaseKey(qaCase.getCaseKey());
                resultEntity.setMetricsBreakdown(breakdown);

                // Persist single case result in a short transaction
                EvaluationResultEntity savedResult = persistenceService.persistResult(resultEntity);

                caseDetails.add(new GenerativeEvaluationRunResponse.CaseEvaluationDetail(
                    savedResult.getId(),
                    qaCase.getCaseKey(),
                    qaCase.getQuestion(),
                    qaCase.getGroundTruth(),
                    pipelineResponse.answer(),
                    retrievedChunkIds,
                    contextEval.score(),
                    answerEval.score(),
                    faithEval.score(),
                    caseDuration,
                    breakdown
                ));

                if (contextEval.success() && answerEval.success() && faithEval.success()) {
                    completedCases++;
                    if (telemetryService != null) {
                        telemetryService.recordEvaluationCase("SUCCESS", clientSelection.providerName());
                    }
                } else {
                    failedCases++;
                    if (telemetryService != null) {
                        telemetryService.recordEvaluationCase("FAILURE", clientSelection.providerName());
                    }
                }
            } catch (Exception e) {
                log.error("Evaluation failed for case {}: {}", qaCase.getCaseKey(), e.getMessage(), e);
                failedCases++;
                if (telemetryService != null) {
                    telemetryService.recordEvaluationCase("FAILURE", clientSelection.providerName());
                }
                long duration = System.currentTimeMillis() - caseStart;
                latenciesMs.add(duration);

                EvaluationResultEntity errEntity = new EvaluationResultEntity(
                    run.getId(),
                    qaCase.getQuestion(),
                    qaCase.getGroundTruth(),
                    new UUID[0],
                    "ERROR: " + e.getMessage(),
                    0.0,
                    0.0,
                    0.0,
                    duration
                );
                errEntity.setCaseKey(qaCase.getCaseKey());
                errEntity.setMetricsBreakdown(Map.of("error", e.getMessage()));
                EvaluationResultEntity savedErr = persistenceService.persistResult(errEntity);

                caseDetails.add(new GenerativeEvaluationRunResponse.CaseEvaluationDetail(
                    savedErr.getId(),
                    qaCase.getCaseKey(),
                    qaCase.getQuestion(),
                    qaCase.getGroundTruth(),
                    "ERROR: " + e.getMessage(),
                    List.of(),
                    0.0,
                    0.0,
                    0.0,
                    duration,
                    Map.of("error", e.getMessage())
                ));
            }
        }

        // 6. Aggregate valid metrics (failed evaluations excluded from scores)
        Double avgContext = contextScores.isEmpty() ? null : average(contextScores);
        Double avgAnswer = answerScores.isEmpty() ? null : average(answerScores);
        Double avgFaith = faithfulnessScores.isEmpty() ? null : average(faithfulnessScores);

        Collections.sort(latenciesMs);
        double latencyP95 = latenciesMs.isEmpty() ? 0.0 : getPercentile(latenciesMs, 95);

        String runStatus = (failedCases == 0) ? "COMPLETED" : (completedCases > 0 ? "PARTIAL_FAILURE" : "FAILED");
        if (telemetryService != null) {
            telemetryService.recordEvaluationRun(runStatus, request.retrievalStrategy());
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("datasetId", datasetId);
        summary.put("datasetVersion", datasetVersion);
        summary.put("totalCases", qaCases.size());
        summary.put("completedCases", completedCases);
        summary.put("failedCases", failedCases);
        summary.put("validContextEvaluations", contextScores.size());
        summary.put("validAnswerEvaluations", answerScores.size());
        summary.put("validFaithfulnessEvaluations", faithfulnessScores.size());
        summary.put("averageContextRelevance", avgContext);
        summary.put("averageAnswerRelevance", avgAnswer);
        summary.put("averageFaithfulness", avgFaith);
        summary.put("latencyP95Ms", latencyP95);
        summary.put("evaluatorProvider", clientSelection.providerName());
        summary.put("isMockEvaluator", clientSelection.isMock());

        ExperimentRunEntity finalizedRun = persistenceService.finalizeRun(
            run.getId(),
            runStatus,
            avgContext,
            avgAnswer,
            avgFaith,
            latencyP95,
            qaCases.size(),
            summary
        );

        return new GenerativeEvaluationRunResponse(
            finalizedRun.getId(),
            experiment.getId(),
            datasetId,
            datasetVersion,
            runStatus,
            request.retrievalStrategy(),
            request.llmModel(),
            qaCases.size(),
            completedCases,
            failedCases,
            avgContext != null ? round(avgContext, 4) : 0.0,
            avgAnswer != null ? round(avgAnswer, 4) : 0.0,
            avgFaith != null ? round(avgFaith, 4) : 0.0,
            round(latencyP95, 2),
            finalizedRun.getCreatedAt(),
            finalizedRun.getCompletedAt(),
            summary,
            caseDetails
        );
    }

    private List<GoldenQaCaseEntity> ensureDatasetAndCases(UUID tenantId, GenerativeEvaluationRunRequest request) {
        String datasetId = request.datasetId();
        int version = request.datasetVersion();

        List<GoldenQaCaseEntity> existingCases = goldenDatasetService.getCases(tenantId, datasetId, version);
        if (!existingCases.isEmpty()) {
            return existingCases;
        }

        // If custom cases provided in request, save them
        if (request.customCases() != null && !request.customCases().isEmpty()) {
            for (GenerativeEvaluationRunRequest.GoldenCaseInput input : request.customCases()) {
                goldenDatasetService.addCase(
                    tenantId,
                    datasetId,
                    version,
                    input.caseKey(),
                    input.question(),
                    input.groundTruth(),
                    input.expectedChunkIds(),
                    input.metadata()
                );
            }
            return goldenDatasetService.getCases(tenantId, datasetId, version);
        }

        // Otherwise seed standard benchmark corpus & QA cases
        return seedStandardGoldenCorpusAndCases(tenantId, datasetId, version);
    }

    private List<GoldenQaCaseEntity> seedStandardGoldenCorpusAndCases(UUID tenantId, String datasetId, int version) {
        String[][] corpusDefs = {
            {
                "PostgreSQL pgvector Architecture",
                "pgvector provides vector similarity search capabilities for PostgreSQL using HNSW and IVFFlat index structures.",
                "How does pgvector support approximate nearest neighbor indexing?",
                "pgvector supports approximate nearest neighbor search using HNSW and IVFFlat index structures."
            },
            {
                "Reciprocal Rank Fusion in RAG",
                "Reciprocal Rank Fusion combines ranked lists from dense vector retrieval and sparse lexical search using rank-based smoothing with parameter k=60.",
                "What is Reciprocal Rank Fusion used for in information retrieval?",
                "Reciprocal Rank Fusion combines ranked lists from dense vector retrieval and sparse lexical search using rank-based smoothing."
            },
            {
                "RCache Memory Datastore Protocol",
                "RCache is an in-memory datastore implementing custom RCP socket frame protocols and memory-bounded LRU eviction without Redis.",
                "How does RCache implement high-throughput memory storage without Redis?",
                "RCache implements custom RCP socket frame protocols and memory-bounded LRU eviction without Redis."
            }
        };

        List<DocumentEntity> existing = documentRepository.findAllByTenantId(tenantId);
        Map<Integer, UUID> chunkMap = new HashMap<>();

        for (int i = 0; i < corpusDefs.length; i++) {
            final int index = i;
            String title = corpusDefs[i][0];
            String content = corpusDefs[i][1];
            String filename = "golden_phase12_" + (i + 1) + ".md";

            Optional<DocumentEntity> existingDoc = existing.stream().filter(d -> filename.equals(d.getFilename())).findFirst();
            DocumentEntity doc = existingDoc.orElseGet(() -> documentRepository.save(new DocumentEntity(
                tenantId,
                filename,
                "text/markdown",
                (long) content.length(),
                "hash_golden12_" + (index + 1),
                "/storage/" + filename,
                Map.of("dataset", datasetId, "topic", title, "seeded", true)
            )));

            List<DocumentChunkEntity> chunks = documentChunkRepository.findAllByDocumentIdOrderByChunkIndexAsc(doc.getId());
            if (chunks.isEmpty()) {
                float[] emb = RagRetrievalService.generatePseudoEmbedding(content, 768);
                String vectorStr = new com.pgvector.PGvector(emb).getValue();
                DocumentChunkEntity chunk = documentChunkRepository.save(new DocumentChunkEntity(
                    doc.getId(),
                    tenantId,
                    0,
                    content,
                    content.split("\\s+").length,
                    vectorStr,
                    Map.of("page", 1, "topic", title, "seeded", true)
                ));
                chunkMap.put(i, chunk.getId());
            } else {
                chunkMap.put(i, chunks.get(0).getId());
            }
        }

        // Add corresponding GoldenQaCaseEntity items
        for (int i = 0; i < corpusDefs.length; i++) {
            String question = corpusDefs[i][2];
            String groundTruth = corpusDefs[i][3];
            UUID chunkId = chunkMap.get(i);

            goldenDatasetService.addCase(
                tenantId,
                datasetId,
                version,
                "case_" + (i + 1),
                question,
                groundTruth,
                chunkId != null ? List.of(chunkId) : List.of(),
                Map.of("topic", corpusDefs[i][0], "autoSeeded", true)
            );
        }

        return goldenDatasetService.getCases(tenantId, datasetId, version);
    }

    private double average(List<Double> values) {
        if (values.isEmpty()) return 0.0;
        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        return sum / values.size();
    }

    private double getPercentile(List<Long> sorted, double percentile) {
        int index = (int) Math.ceil((percentile / 100.0) * sorted.size()) - 1;
        index = Math.max(0, Math.min(index, sorted.size() - 1));
        return sorted.get(index);
    }

    private double round(double val, int decimals) {
        double factor = Math.pow(10, decimals);
        return Math.round(val * factor) / factor;
    }
}
