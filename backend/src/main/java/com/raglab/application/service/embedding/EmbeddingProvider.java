package com.raglab.application.service.embedding;

import java.util.List;

public interface EmbeddingProvider {
    int getDimension();
    float[] generateEmbedding(String text);
    List<float[]> generateEmbeddings(List<String> texts);

    default float[] generateDocumentEmbedding(String text) {
        return generateEmbedding(text);
    }

    default float[] generateQueryEmbedding(String query) {
        return generateEmbedding(query);
    }

    default List<float[]> generateDocumentEmbeddings(List<String> texts) {
        return generateEmbeddings(texts);
    }
}
