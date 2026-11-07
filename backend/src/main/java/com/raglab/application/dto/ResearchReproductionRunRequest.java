package com.raglab.application.dto;

import java.util.List;

public record ResearchReproductionRunRequest(
    String datasetPath,
    List<String> experiments, // "HYDE", "RRF", "LOST_IN_THE_MIDDLE"
    Integer topK,
    Integer rrfK,
    String executionMode, // "REAL" or "MOCK"
    Integer trialsPerPosition // for LostInTheMiddle
) {
    public ResearchReproductionRunRequest {
        if (topK == null || topK <= 0) topK = 5;
        if (rrfK == null || rrfK <= 0) rrfK = 60;
        if (trialsPerPosition == null || trialsPerPosition <= 0) trialsPerPosition = 20;
        if (executionMode == null || executionMode.isBlank()) executionMode = "MOCK";
        if (experiments == null || experiments.isEmpty()) {
            experiments = List.of("HYDE", "RRF", "LOST_IN_THE_MIDDLE");
        }
    }

    public ResearchReproductionRunRequest(
        String datasetPath,
        List<String> experiments,
        Integer topK,
        Integer rrfK
    ) {
        this(datasetPath, experiments, topK, rrfK, "MOCK", 20);
    }
}

