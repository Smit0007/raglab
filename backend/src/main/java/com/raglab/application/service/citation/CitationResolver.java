package com.raglab.application.service.citation;

import com.raglab.application.dto.CitationResponse;
import com.raglab.application.dto.VectorSearchResult;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves bracketed citation markers (e.g., [1], [2]) from generated answer text
 * strictly against the retrieved candidate chunks supplied to the model.
 */
@Component
public class CitationResolver {

    private static final Pattern CITATION_PATTERN = Pattern.compile("\\[(\\d+)\\]");

    public record ResolutionResult(
        List<CitationResponse> validCitations,
        List<Integer> outOfRangeIndices,
        Set<Integer> referencedIndices
    ) {}

    /**
     * Resolves citations from generated answer text strictly against supplied chunks.
     *
     * @param answerText Generated answer containing potential citation tokens.
     * @param suppliedChunks The exact ordered list of chunks provided in the model prompt context.
     * @param documentNames Map of documentId to human-readable document filename.
     */
    public ResolutionResult resolve(
        String answerText,
        List<VectorSearchResult> suppliedChunks,
        Map<UUID, String> documentNames
    ) {
        if (answerText == null || answerText.isBlank() || suppliedChunks == null || suppliedChunks.isEmpty()) {
            return new ResolutionResult(List.of(), List.of(), Set.of());
        }

        Matcher matcher = CITATION_PATTERN.matcher(answerText);
        Set<Integer> foundIndices = new TreeSet<>();
        while (matcher.find()) {
            try {
                int index = Integer.parseInt(matcher.group(1));
                foundIndices.add(index);
            } catch (NumberFormatException ignored) {}
        }

        List<CitationResponse> validCitations = new ArrayList<>();
        List<Integer> outOfRange = new ArrayList<>();

        for (int idx : foundIndices) {
            // 1-based indexing for citations
            if (idx >= 1 && idx <= suppliedChunks.size()) {
                VectorSearchResult chunk = suppliedChunks.get(idx - 1);
                String docName = (documentNames != null && documentNames.containsKey(chunk.documentId()))
                    ? documentNames.get(chunk.documentId())
                    : "document_" + chunk.documentId().toString().substring(0, 8);

                Integer pageNumber = null;
                if (chunk.metadata() != null && chunk.metadata().get("page") instanceof Number num) {
                    pageNumber = num.intValue();
                }

                String snippet = chunk.content() != null ? chunk.content() : "";
                if (snippet.length() > 200) {
                    snippet = snippet.substring(0, 200) + "...";
                }

                double score = chunk.score() != null ? chunk.score() : 0.0;

                validCitations.add(new CitationResponse(
                    idx,
                    chunk.chunkId(),
                    chunk.documentId(),
                    docName,
                    pageNumber,
                    snippet,
                    score
                ));
            } else {
                outOfRange.add(idx);
            }
        }

        return new ResolutionResult(
            Collections.unmodifiableList(validCitations),
            Collections.unmodifiableList(outOfRange),
            Collections.unmodifiableSet(foundIndices)
        );
    }
}

