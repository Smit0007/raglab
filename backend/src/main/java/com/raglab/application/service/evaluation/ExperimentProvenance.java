package com.raglab.application.service.evaluation;

import java.time.Instant;
import java.util.UUID;

/**
 * Encapsulates the execution provenance for an evaluation benchmark experiment.
 * Enforces strict distinction between genuine model runs, local-gateway, and mock validation.
 */
public record ExperimentProvenance(
    UUID experimentId,
    String executionMode, // "REAL" or "MOCK"
    String classification, // "EMPIRICALLY_VERIFIED", "PARTIALLY_EMPIRICAL_LOCAL_GATEWAY", "MOCK_VALIDATION", "BLOCKED"
    String provider,
    String model,
    Double temperature,
    String gitCommit,
    String datasetChecksumSha256,
    Instant executedAt
) {
    public static ExperimentProvenance create(
        String executionMode,
        String classification,
        String provider,
        String model,
        Double temperature,
        String datasetChecksum
    ) {
        return new ExperimentProvenance(
            UUID.randomUUID(),
            executionMode != null ? executionMode : "MOCK",
            classification != null ? classification : "MOCK_VALIDATION",
            provider != null ? provider : "mock",
            model != null ? model : "mock-v1",
            temperature != null ? temperature : 0.0,
            resolveGitCommit(),
            datasetChecksum != null ? datasetChecksum : "unknown",
            Instant.now()
        );
    }

    private static String resolveGitCommit() {
        try {
            Process process = Runtime.getRuntime().exec(new String[]{"git", "rev-parse", "--short", "HEAD"});
            try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()))) {
                String line = reader.readLine();
                if (line != null && !line.isBlank()) {
                    return line.trim();
                }
            }
        } catch (Exception ignored) {}
        return "HEAD-uncommitted";
    }
}

