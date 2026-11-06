package com.raglab.application.service.evaluation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class BenchmarkDatasetLoaderTest {

    private final BenchmarkDatasetLoader loader = new BenchmarkDatasetLoader(new com.fasterxml.jackson.databind.ObjectMapper());

    @Test
    @DisplayName("Successfully load and validate golden benchmark dataset JSONL")
    void testLoadGoldenDataset() {
        BenchmarkDatasetLoader.BenchmarkDataset dataset = loader.loadDataset("evaluation/datasets/golden_benchmark_dataset.jsonl");

        assertThat(dataset).isNotNull();
        assertThat(dataset.cases()).hasSize(5);
        assertThat(dataset.cases().get(0).queryId()).isEqualTo("q1");
        assertThat(dataset.cases().get(0).goldDocId()).isEqualTo("doc_pgvector");
    }

    @Test
    @DisplayName("Reject non-existent dataset with clear error")
    void testRejectNonExistent() {
        assertThatThrownBy(() -> loader.loadDataset("non_existent_dataset.jsonl"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("does not exist");
    }

    @Test
    @DisplayName("Reject empty dataset")
    void testRejectEmptyDataset(@TempDir Path tempDir) throws IOException {
        Path emptyFile = tempDir.resolve("empty.jsonl");
        Files.createFile(emptyFile);

        assertThatThrownBy(() -> loader.loadDataset(emptyFile.toString()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("contains 0 valid evaluation queries");
    }

    @Test
    @DisplayName("Reject malformed entry with missing required fields")
    void testRejectMalformedEntry(@TempDir Path tempDir) throws IOException {
        Path badFile = tempDir.resolve("bad.jsonl");
        Files.writeString(badFile, "{\"query_id\": \"q1\", \"difficulty\": \"easy\"}\n");

        assertThatThrownBy(() -> loader.loadDataset(badFile.toString()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("malformed JSON");
    }
}
