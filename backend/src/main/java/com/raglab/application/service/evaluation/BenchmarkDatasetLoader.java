package com.raglab.application.service.evaluation;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Validated loader for Golden Benchmark Datasets (.jsonl).
 * Rejects empty or malformed datasets and guarantees non-empty query and gold document mapping.
 */
@Component
public class BenchmarkDatasetLoader {

    private static final Logger log = LoggerFactory.getLogger(BenchmarkDatasetLoader.class);
    private final ObjectMapper objectMapper;

    public BenchmarkDatasetLoader(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BenchmarkCase(
        @JsonProperty(value = "query_id", required = true) String queryId,
        @JsonProperty(value = "query", required = true) String query,
        @JsonProperty(value = "gold_doc_id", required = true) String goldDocId,
        @JsonProperty("difficulty") String difficulty
    ) {
        public void validate(int lineNum) {
            if (queryId == null || queryId.isBlank()) {
                throw new IllegalArgumentException("Line " + lineNum + ": query_id is required and cannot be blank");
            }
            if (query == null || query.isBlank()) {
                throw new IllegalArgumentException("Line " + lineNum + ": query is required and cannot be blank");
            }
            if (goldDocId == null || goldDocId.isBlank()) {
                throw new IllegalArgumentException("Line " + lineNum + ": gold_doc_id is required and cannot be blank");
            }
        }
    }

    public record BenchmarkDataset(
        String datasetId,
        String version,
        String sourcePath,
        String checksumSha256,
        List<BenchmarkCase> cases
    ) {
        public BenchmarkDataset(String datasetId, String version, String sourcePath, List<BenchmarkCase> cases) {
            this(datasetId, version, sourcePath, computeChecksum(cases), cases);
        }

        private static String computeChecksum(List<BenchmarkCase> cases) {
            try {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                if (cases != null) {
                    for (BenchmarkCase c : cases) {
                        md.update((c.queryId() + ":" + c.query() + ":" + c.goldDocId()).getBytes(StandardCharsets.UTF_8));
                    }
                }
                byte[] digest = md.digest();
                StringBuilder hex = new StringBuilder();
                for (byte b : digest) {
                    hex.append(String.format("%02x", b));
                }
                return hex.toString();
            } catch (Exception e) {
                return "unknown";
            }
        }
    }

    public BenchmarkDataset loadDataset(String filePathString) {
        if (filePathString == null || filePathString.isBlank()) {
            throw new IllegalArgumentException("Dataset file path cannot be empty");
        }

        Path path = Paths.get(filePathString);
        if (!Files.exists(path)) {
            // Check relative to working directory or project root
            Path parentResolve = Paths.get("..").resolve(filePathString).normalize();
            Path altPath = Paths.get("evaluation/datasets", filePathString);
            Path parentAltPath = Paths.get("..", "evaluation/datasets", filePathString).normalize();

            if (Files.exists(parentResolve)) {
                path = parentResolve;
            } else if (Files.exists(altPath)) {
                path = altPath;
            } else if (Files.exists(parentAltPath)) {
                path = parentAltPath;
            } else {
                throw new IllegalArgumentException("Dataset file does not exist at: " + filePathString);
            }
        }

        List<BenchmarkCase> cases = new ArrayList<>();
        int lineNum = 0;
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                BenchmarkCase item;
                try {
                    item = objectMapper.readValue(line, BenchmarkCase.class);
                } catch (Exception parseEx) {
                    throw new IllegalArgumentException("Line " + lineNum + ": malformed JSON - " + parseEx.getMessage(), parseEx);
                }
                item.validate(lineNum);
                cases.add(item);
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to read dataset from: " + path.toAbsolutePath(), e);
        }

        if (cases.isEmpty()) {
            throw new IllegalArgumentException("Dataset at " + path.toAbsolutePath() + " contains 0 valid evaluation queries. Empty datasets are rejected.");
        }

        log.info("Successfully loaded benchmark dataset with {} cases from {}", cases.size(), path.toAbsolutePath());
        return new BenchmarkDataset(
            path.getFileName().toString().replace(".jsonl", ""),
            "v1.0",
            path.toAbsolutePath().toString(),
            cases
        );
    }
}
