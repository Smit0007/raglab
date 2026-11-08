package com.raglab.api;

import com.raglab.application.dto.GenerativeEvaluationRunRequest;
import com.raglab.application.dto.GenerativeEvaluationRunResponse;
import com.raglab.application.dto.RetrievalEvaluationRequest;
import com.raglab.application.dto.RetrievalEvaluationResponse;
import com.raglab.application.service.RetrievalEvaluationService;
import com.raglab.application.service.evaluation.GenerativeEvaluationRunner;
import com.raglab.application.service.evaluation.GoldenDatasetService;
import com.raglab.application.service.evaluation.ResearchReproductionService;
import com.raglab.domain.entity.EvaluationResultEntity;
import com.raglab.domain.entity.ExperimentRunEntity;
import com.raglab.domain.entity.GoldenDatasetEntity;
import com.raglab.domain.entity.GoldenQaCaseEntity;
import com.raglab.domain.repository.EvaluationResultRepository;
import com.raglab.domain.repository.ExperimentRunRepository;
import com.raglab.infrastructure.security.TenantAccessDeniedException;
import com.raglab.infrastructure.security.TenantContextHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/v1/evaluations")
public class EvaluationController {

    private final RetrievalEvaluationService retrievalEvaluationService;
    private final GenerativeEvaluationRunner generativeEvaluationRunner;
    private final GoldenDatasetService goldenDatasetService;
    private final ExperimentRunRepository experimentRunRepository;
    private final EvaluationResultRepository evaluationResultRepository;
    private final ResearchReproductionService researchReproductionService;

    public EvaluationController(
        RetrievalEvaluationService retrievalEvaluationService,
        GenerativeEvaluationRunner generativeEvaluationRunner,
        GoldenDatasetService goldenDatasetService,
        ExperimentRunRepository experimentRunRepository,
        EvaluationResultRepository evaluationResultRepository,
        ResearchReproductionService researchReproductionService
    ) {
        this.retrievalEvaluationService = retrievalEvaluationService;
        this.generativeEvaluationRunner = generativeEvaluationRunner;
        this.goldenDatasetService = goldenDatasetService;
        this.experimentRunRepository = experimentRunRepository;
        this.evaluationResultRepository = evaluationResultRepository;
        this.researchReproductionService = researchReproductionService;
    }

    @PostMapping("/run-retrieval")
    public ResponseEntity<RetrievalEvaluationResponse> runRetrievalEvaluation(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @RequestBody(required = false) RetrievalEvaluationRequest request
    ) {
        UUID tenantId = resolveTenantId(headerTenantId);
        RetrievalEvaluationRequest resolvedRequest = (request != null)
            ? request
            : new RetrievalEvaluationRequest("golden_docs_v1", "HYBRID_RRF", 5, true);

        RetrievalEvaluationResponse response = retrievalEvaluationService.runRetrievalEvaluation(tenantId, resolvedRequest);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/run-generative")
    public ResponseEntity<GenerativeEvaluationRunResponse> runGenerativeEvaluation(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @RequestBody(required = false) GenerativeEvaluationRunRequest request
    ) {
        UUID tenantId = resolveTenantId(headerTenantId);
        GenerativeEvaluationRunRequest resolvedRequest = (request != null)
            ? request
            : new GenerativeEvaluationRunRequest("golden_qa_v1", 1, "HYBRID_RRF", "llama3:8b", 5, false, null);

        GenerativeEvaluationRunResponse response = generativeEvaluationRunner.runEvaluation(tenantId, resolvedRequest);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/runs/{runId}")
    public ResponseEntity<Map<String, Object>> getRunStatus(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @PathVariable("runId") UUID runId
    ) {
        UUID tenantId = resolveTenantId(headerTenantId);
        Optional<ExperimentRunEntity> runOpt = experimentRunRepository.findByIdAndTenantId(runId, tenantId);
        if (runOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        ExperimentRunEntity run = runOpt.get();
        List<EvaluationResultEntity> results = evaluationResultRepository.findAllByRunIdAndTenantId(runId, tenantId);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("runId", run.getId());
        resp.put("experimentId", run.getExperimentId());
        resp.put("tenantId", run.getTenantId());
        resp.put("name", run.getName());
        resp.put("status", run.getStatus());
        resp.put("retrievalStrategy", run.getRetrievalStrategy());
        resp.put("llmModel", run.getLlmModel());
        resp.put("totalQueries", run.getTotalQueries());
        resp.put("contextRelevanceScore", run.getContextRelevanceScore());
        resp.put("answerRelevanceScore", run.getAnswerRelevanceScore());
        resp.put("groundednessScore", run.getGroundednessScore());
        resp.put("latencyP95Ms", run.getLatencyP95Ms());
        resp.put("createdAt", run.getCreatedAt());
        resp.put("completedAt", run.getCompletedAt());
        resp.put("metricsSummary", run.getMetricsSummary());
        resp.put("resultsCount", results.size());

        return ResponseEntity.ok(resp);
    }

    @GetMapping("/runs/{runId}/results")
    public ResponseEntity<List<EvaluationResultEntity>> getRunResults(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @PathVariable("runId") UUID runId
    ) {
        UUID tenantId = resolveTenantId(headerTenantId);
        Optional<ExperimentRunEntity> runOpt = experimentRunRepository.findByIdAndTenantId(runId, tenantId);
        if (runOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        List<EvaluationResultEntity> results = evaluationResultRepository.findAllByRunIdAndTenantId(runId, tenantId);
        return ResponseEntity.ok(results);
    }

    @GetMapping("/datasets")
    public ResponseEntity<List<GoldenDatasetEntity>> listDatasets(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId
    ) {
        UUID tenantId = resolveTenantId(headerTenantId);
        return ResponseEntity.ok(goldenDatasetService.listDatasets(tenantId));
    }

    @GetMapping("/datasets/{datasetId}/cases")
    public ResponseEntity<List<GoldenQaCaseEntity>> listCases(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @PathVariable("datasetId") String datasetId,
        @RequestParam(name = "version", defaultValue = "1") Integer version
    ) {
        UUID tenantId = resolveTenantId(headerTenantId);
        return ResponseEntity.ok(goldenDatasetService.getCases(tenantId, datasetId, version));
    }

    @PostMapping("/research/reproduce")
    public ResponseEntity<List<Object>> runResearchBenchmarks(
        @RequestHeader(value = "X-Tenant-ID", required = false) UUID headerTenantId,
        @RequestBody(required = false) com.raglab.application.dto.ResearchReproductionRunRequest request
    ) {
        UUID tenantId = resolveTenantId(headerTenantId);
        com.raglab.application.dto.ResearchReproductionRunRequest resolvedRequest = (request != null)
            ? request
            : new com.raglab.application.dto.ResearchReproductionRunRequest("evaluation/datasets/golden_benchmark_dataset.jsonl", List.of("HYDE", "RRF", "LOST_IN_THE_MIDDLE"), 5, 60, "MOCK", 20);

        List<Object> results = researchReproductionService.runFullBenchmarkSuite(tenantId, resolvedRequest);
        return ResponseEntity.ok(results);
    }

    private UUID resolveTenantId(UUID headerTenantId) {
        UUID authenticatedTenantId = TenantContextHolder.getRequiredTenantId();
        if (headerTenantId != null && !headerTenantId.equals(authenticatedTenantId)) {
            throw new TenantAccessDeniedException("Tenant identity mismatch");
        }
        return authenticatedTenantId;
    }
}
