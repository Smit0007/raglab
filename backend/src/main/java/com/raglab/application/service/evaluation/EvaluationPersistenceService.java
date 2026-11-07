package com.raglab.application.service.evaluation;

import com.raglab.domain.entity.EvaluationResultEntity;
import com.raglab.domain.entity.ExperimentEntity;
import com.raglab.domain.entity.ExperimentRunEntity;
import com.raglab.domain.repository.EvaluationResultRepository;
import com.raglab.domain.repository.ExperimentRepository;
import com.raglab.domain.repository.ExperimentRunRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Encapsulates short, discrete database transactions for experiment and run state management.
 * Ensures transactions do NOT remain open across external LLM and retrieval calls.
 */
@Service
public class EvaluationPersistenceService {

    private final ExperimentRepository experimentRepository;
    private final ExperimentRunRepository experimentRunRepository;
    private final EvaluationResultRepository evaluationResultRepository;

    public EvaluationPersistenceService(
        ExperimentRepository experimentRepository,
        ExperimentRunRepository experimentRunRepository,
        EvaluationResultRepository evaluationResultRepository
    ) {
        this.experimentRepository = experimentRepository;
        this.experimentRunRepository = experimentRunRepository;
        this.evaluationResultRepository = evaluationResultRepository;
    }

    public record InitializedExperiment(
        ExperimentEntity experiment,
        ExperimentRunEntity run
    ) {}

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public InitializedExperiment initializeExperimentAndRun(
        UUID tenantId,
        String datasetId,
        int datasetVersion,
        String strategy,
        String llmModel,
        int topK,
        String evaluatorProvider,
        boolean isMockEvaluator
    ) {
        ExperimentEntity experiment = experimentRepository.save(new ExperimentEntity(
            tenantId,
            "Generative Eval: " + datasetId + " v" + datasetVersion,
            "Phase 12 offline evaluation for dataset " + datasetId + " using " + strategy,
            datasetId,
            Map.of(
                "version", datasetVersion,
                "strategy", strategy,
                "llmModel", llmModel,
                "topK", topK,
                "evaluatorProvider", evaluatorProvider,
                "isMockEvaluator", isMockEvaluator
            )
        ));

        ExperimentRunEntity run = experimentRunRepository.save(new ExperimentRunEntity(
            experiment.getId(),
            tenantId,
            "GenRun-" + strategy + "-" + System.currentTimeMillis(),
            strategy,
            llmModel
        ));

        return new InitializedExperiment(experiment, run);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public EvaluationResultEntity persistResult(EvaluationResultEntity result) {
        return evaluationResultRepository.save(result);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ExperimentRunEntity finalizeRun(
        UUID runId,
        String status,
        Double avgContext,
        Double avgAnswer,
        Double avgFaithfulness,
        Double latencyP95,
        int totalCases,
        Map<String, Object> metricsSummary
    ) {
        ExperimentRunEntity run = experimentRunRepository.findById(runId)
            .orElseThrow(() -> new IllegalArgumentException("Run not found: " + runId));

        run.setStatus(status);
        run.setContextRelevanceScore(avgContext);
        run.setAnswerRelevanceScore(avgAnswer);
        run.setGroundednessScore(avgFaithfulness);
        run.setLatencyP95Ms(latencyP95);
        run.setTotalQueries(totalCases);
        run.setCompletedAt(Instant.now());
        run.setMetricsSummary(metricsSummary);

        return experimentRunRepository.save(run);
    }
}

