package com.raglab;

import com.raglab.application.service.chunking.HierarchicalChunk;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class Phase25HierarchicalChunkingTest {

    @Test
    @DisplayName("Verify hierarchical document parsing generates parent-child relationships")
    void testHierarchicalParsing() {
        String document = """
            Spring Boot simplifies microservices and production deployments. It provides opinionated defaults and embedded servers.
            
            PostgreSQL with pgvector provides efficient HNSW index searches for vector similarity.
            
            RCache delivers an in-memory high throughput caching tier over custom RCP frames.
            """;

        List<HierarchicalChunk> chunks = HierarchicalChunk.parseHierarchy(document, 30, 10);
        assertThat(chunks).isNotEmpty();

        long parentCount = chunks.stream().filter(c -> c.hierarchyLevel() == 0).count();
        long childCount = chunks.stream().filter(c -> c.hierarchyLevel() == 1).count();

        assertThat(parentCount).isGreaterThan(0);
        assertThat(childCount).isGreaterThan(0);

        // Verify child chunks have parentChunkId pointing to parent
        for (HierarchicalChunk chunk : chunks) {
            if (chunk.hierarchyLevel() == 1) {
                assertThat(chunk.parentChunkId()).isNotNull();
            }
        }
    }
}

