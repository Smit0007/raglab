package com.raglab.application.service.chunking;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Hierarchical Document Chunk representation linking Parent (large contextual windows)
 * to Child chunks (small, targeted passages for precise vector retrieval).
 */
public record HierarchicalChunk(
    UUID chunkId,
    UUID parentChunkId,
    int hierarchyLevel, // 0 = Parent, 1 = Child
    String content,
    int tokenCount
) {
    public static List<HierarchicalChunk> parseHierarchy(String documentText, int parentTokenSize, int childTokenSize) {
        List<HierarchicalChunk> result = new ArrayList<>();
        if (documentText == null || documentText.isBlank()) return result;

        String[] paragraphs = documentText.split("\n\n+");
        StringBuilder parentBuf = new StringBuilder();

        for (String para : paragraphs) {
            if (parentBuf.length() + para.length() > parentTokenSize * 4) { // approx chars
                if (!parentBuf.isEmpty()) {
                    UUID parentId = UUID.randomUUID();
                    String parentText = parentBuf.toString().trim();
                    result.add(new HierarchicalChunk(parentId, null, 0, parentText, parentText.split("\\s+").length));

                    // Generate child chunks
                    String[] childSentences = parentText.split("\\. ");
                    for (String sentence : childSentences) {
                        if (!sentence.isBlank()) {
                            result.add(new HierarchicalChunk(
                                UUID.randomUUID(), parentId, 1, sentence.trim(), sentence.split("\\s+").length
                            ));
                        }
                    }
                    parentBuf.setLength(0);
                }
            }
            parentBuf.append(para).append("\n\n");
        }

        if (!parentBuf.isEmpty()) {
            UUID parentId = UUID.randomUUID();
            String parentText = parentBuf.toString().trim();
            result.add(new HierarchicalChunk(parentId, null, 0, parentText, parentText.split("\\s+").length));
            String[] childSentences = parentText.split("\\. ");
            for (String sentence : childSentences) {
                if (!sentence.isBlank()) {
                    result.add(new HierarchicalChunk(
                        UUID.randomUUID(), parentId, 1, sentence.trim(), sentence.split("\\s+").length
                    ));
                }
            }
        }

        return result;
    }
}

