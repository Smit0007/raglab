package com.raglab.application.service.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates and extracts structured JSON responses from LLM evaluator output.
 * Ensures scores are strictly non-negative doubles between 0.0 and 1.0, and extracts rationales.
 */
public final class EvaluatorResponseParser {

    private static final Logger log = LoggerFactory.getLogger(EvaluatorResponseParser.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Pattern JSON_BLOCK_PATTERN = Pattern.compile("(?s)\\{.*?\"score\".*?\\}");

    private EvaluatorResponseParser() {}

    public record ParsedEvaluation(
        double score,
        String rationale,
        boolean valid,
        String errorMessage
    ) {}

    public static ParsedEvaluation parse(String rawResponse) {
        if (rawResponse == null || rawResponse.isBlank()) {
            return new ParsedEvaluation(0.0, "", false, "Empty response from evaluator");
        }

        String candidateJson = rawResponse.trim();
        // Check for markdown code fences
        if (candidateJson.contains("```json")) {
            int start = candidateJson.indexOf("```json") + 7;
            int end = candidateJson.indexOf("```", start);
            if (end > start) {
                candidateJson = candidateJson.substring(start, end).trim();
            }
        } else if (candidateJson.contains("```")) {
            int start = candidateJson.indexOf("```") + 3;
            int end = candidateJson.indexOf("```", start);
            if (end > start) {
                candidateJson = candidateJson.substring(start, end).trim();
            }
        }

        try {
            JsonNode root = OBJECT_MAPPER.readTree(candidateJson);
            return extractScoreAndRationale(root);
        } catch (Exception e) {
            // Attempt regex block extraction if surrounded by prose
            Matcher matcher = JSON_BLOCK_PATTERN.matcher(candidateJson);
            if (matcher.find()) {
                try {
                    JsonNode root = OBJECT_MAPPER.readTree(matcher.group(0));
                    return extractScoreAndRationale(root);
                } catch (Exception ignored) {
                }
            }
            log.warn("Failed to parse evaluator response as JSON: {}", rawResponse);
            return new ParsedEvaluation(0.0, "", false, "Malformed evaluator JSON: " + e.getMessage());
        }
    }

    private static ParsedEvaluation extractScoreAndRationale(JsonNode node) {
        if (!node.has("score")) {
            return new ParsedEvaluation(0.0, "", false, "Missing 'score' field in evaluator output");
        }

        JsonNode scoreNode = node.get("score");
        if (!scoreNode.isNumber()) {
            return new ParsedEvaluation(0.0, "", false, "'score' field must be a numeric value");
        }

        double score = scoreNode.asDouble();
        if (Double.isNaN(score) || Double.isInfinite(score)) {
            return new ParsedEvaluation(0.0, "", false, "'score' value is NaN or Infinite");
        }

        // Clamp or validate 0.0 to 1.0 range
        if (score < 0.0 || score > 1.0) {
            // If scale was 0-10 or 0-100, normalize cautiously, otherwise flag as out-of-range
            if (score <= 5.0 && score > 1.0) {
                score = score / 5.0;
            } else if (score <= 10.0 && score > 1.0) {
                score = score / 10.0;
            } else if (score <= 100.0 && score > 10.0) {
                score = score / 100.0;
            } else {
                return new ParsedEvaluation(0.0, "", false, "Score out of valid bounds: " + score);
            }
        }

        String rationale = node.has("rationale") ? node.get("rationale").asText("").trim() : "";
        return new ParsedEvaluation(score, rationale, true, null);
    }
}

