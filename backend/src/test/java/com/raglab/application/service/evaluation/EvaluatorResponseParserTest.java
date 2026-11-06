package com.raglab.application.service.evaluation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EvaluatorResponseParserTest {

    @Test
    @DisplayName("Parses standard clean JSON evaluator response")
    void testCleanJson() {
        String json = """
            {
              "score": 0.85,
              "rationale": "Context directly supports the primary claims."
            }
            """;
        EvaluatorResponseParser.ParsedEvaluation parsed = EvaluatorResponseParser.parse(json);
        assertTrue(parsed.valid());
        assertEquals(0.85, parsed.score(), 0.001);
        assertEquals("Context directly supports the primary claims.", parsed.rationale());
        assertNull(parsed.errorMessage());
    }

    @Test
    @DisplayName("Parses JSON embedded in markdown fences")
    void testMarkdownCodeFences() {
        String response = """
            Here is the evaluation:
            ```json
            {
              "score": 0.9,
              "rationale": "High relevance and alignment."
            }
            ```
            Hope this helps!
            """;
        EvaluatorResponseParser.ParsedEvaluation parsed = EvaluatorResponseParser.parse(response);
        assertTrue(parsed.valid());
        assertEquals(0.9, parsed.score(), 0.001);
        assertEquals("High relevance and alignment.", parsed.rationale());
    }

    @Test
    @DisplayName("Normalizes 0-10 or 0-100 scales to 0.0-1.0")
    void testScaleNormalization() {
        String json10 = "{\"score\": 8.0, \"rationale\": \"Good\"}";
        EvaluatorResponseParser.ParsedEvaluation parsed10 = EvaluatorResponseParser.parse(json10);
        assertTrue(parsed10.valid());
        assertEquals(0.8, parsed10.score(), 0.001);

        String json100 = "{\"score\": 75.0, \"rationale\": \"Decent\"}";
        EvaluatorResponseParser.ParsedEvaluation parsed100 = EvaluatorResponseParser.parse(json100);
        assertTrue(parsed100.valid());
        assertEquals(0.75, parsed100.score(), 0.001);
    }

    @Test
    @DisplayName("Rejects malformed JSON and missing score field")
    void testMalformedAndMissingScore() {
        EvaluatorResponseParser.ParsedEvaluation empty = EvaluatorResponseParser.parse("");
        assertFalse(empty.valid());
        assertNotNull(empty.errorMessage());

        EvaluatorResponseParser.ParsedEvaluation noScore = EvaluatorResponseParser.parse("{\"rationale\": \"Missing score\"}");
        assertFalse(noScore.valid());
        assertTrue(noScore.errorMessage().contains("Missing 'score'"));

        EvaluatorResponseParser.ParsedEvaluation nonNumeric = EvaluatorResponseParser.parse("{\"score\": \"high\", \"rationale\": \"text\"}");
        assertFalse(nonNumeric.valid());
        assertTrue(nonNumeric.errorMessage().contains("numeric"));

        EvaluatorResponseParser.ParsedEvaluation outOfRange = EvaluatorResponseParser.parse("{\"score\": 150.0, \"rationale\": \"Too high\"}");
        assertFalse(outOfRange.valid());
        assertTrue(outOfRange.errorMessage().contains("out of valid bounds"));
    }
}

