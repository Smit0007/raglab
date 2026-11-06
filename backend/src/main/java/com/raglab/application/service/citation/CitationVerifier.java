package com.raglab.application.service.citation;

import com.raglab.application.dto.CitationResponse;
import com.raglab.application.dto.VectorSearchResult;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Verifies citation factual entailment and detects unsupported or hallucinated claims.
 */
@Component
public class CitationVerifier {

    private static final Pattern SENTENCE_CITATION_PATTERN = Pattern.compile("([^.!?\\n]+(?:\\[\\d+\\])+[^.!?\\n]*[.!?]?)");
    private static final Pattern BRACKET_PATTERN = Pattern.compile("\\[(\\d+)\\]");

    public record ClaimVerification(
        String sentence,
        List<Integer> citationIndices,
        boolean isGrounded,
        String status, // VERIFIED, UNVERIFIED, OUT_OF_RANGE
        String reason
    ) {}

    public record VerificationReport(
        boolean allClaimsGrounded,
        int totalClaimsWithCitations,
        int verifiedClaims,
        int unverifiedClaims,
        List<ClaimVerification> claims,
        List<Integer> outOfRangeCitations
    ) {}

    public VerificationReport verify(
        String answerText,
        List<VectorSearchResult> suppliedChunks,
        CitationResolver.ResolutionResult resolution
    ) {
        if (answerText == null || answerText.isBlank() || suppliedChunks == null || suppliedChunks.isEmpty()) {
            return new VerificationReport(true, 0, 0, 0, List.of(), List.of());
        }

        List<ClaimVerification> claimVerifications = new ArrayList<>();
        int verifiedCount = 0;
        int unverifiedCount = 0;

        // Break text into sentences or statements that carry citation markers
        String[] lines = answerText.split("\\n+");
        for (String line : lines) {
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }

            Matcher matcher = BRACKET_PATTERN.matcher(line);
            List<Integer> lineCitations = new ArrayList<>();
            while (matcher.find()) {
                lineCitations.add(Integer.parseInt(matcher.group(1)));
            }

            if (!lineCitations.isEmpty()) {
                boolean hasOutOfRange = lineCitations.stream().anyMatch(idx -> idx < 1 || idx > suppliedChunks.size());

                if (hasOutOfRange) {
                    claimVerifications.add(new ClaimVerification(
                        line,
                        lineCitations,
                        false,
                        "OUT_OF_RANGE",
                        "Contains citation index not present in retrieved context"
                    ));
                    unverifiedCount++;
                } else {
                    // Check lexical overlap between the claim and the cited chunk(s)
                    boolean entails = checkLexicalEntailment(line, lineCitations, suppliedChunks);
                    if (entails) {
                        claimVerifications.add(new ClaimVerification(
                            line,
                            lineCitations,
                            true,
                            "VERIFIED",
                            "Supported by referenced chunk text"
                        ));
                        verifiedCount++;
                    } else {
                        claimVerifications.add(new ClaimVerification(
                            line,
                            lineCitations,
                            false,
                            "UNVERIFIED",
                            "Claim keywords not adequately supported by cited chunk text"
                        ));
                        unverifiedCount++;
                    }
                }
            }
        }

        boolean allGrounded = unverifiedCount == 0 && resolution.outOfRangeIndices().isEmpty();

        return new VerificationReport(
            allGrounded,
            claimVerifications.size(),
            verifiedCount,
            unverifiedCount,
            Collections.unmodifiableList(claimVerifications),
            resolution.outOfRangeIndices()
        );
    }

    private boolean checkLexicalEntailment(
        String statement,
        List<Integer> citedIndices,
        List<VectorSearchResult> suppliedChunks
    ) {
        // Remove brackets [1], punctuation, and short stopwords
        String cleanStatement = statement.replaceAll("\\[\\d+\\]", " ")
            .replaceAll("[^a-zA-Z0-9\\s]", " ")
            .toLowerCase();

        Set<String> statementWords = new HashSet<>(Arrays.asList(cleanStatement.split("\\s+")));
        statementWords.removeIf(w -> w.length() <= 3 || isStopword(w));

        if (statementWords.isEmpty()) {
            return true; // Trivial or no significant content words
        }

        StringBuilder combinedCitedContent = new StringBuilder();
        for (int idx : citedIndices) {
            if (idx >= 1 && idx <= suppliedChunks.size()) {
                combinedCitedContent.append(suppliedChunks.get(idx - 1).content()).append(" ");
            }
        }

        String citedText = combinedCitedContent.toString().toLowerCase();

        // Calculate overlap ratio of content words in cited chunks
        long matchingWords = statementWords.stream()
            .filter(w -> citedText.contains(w))
            .count();

        double overlap = (double) matchingWords / statementWords.size();
        return overlap >= 0.40; // At least 40% significant keyword grounding
    }

    private boolean isStopword(String word) {
        return switch (word) {
            case "the", "this", "that", "with", "from", "have", "been", "were", "what", "which", "there", "their", "based", "according" -> true;
            default -> false;
        };
    }
}

