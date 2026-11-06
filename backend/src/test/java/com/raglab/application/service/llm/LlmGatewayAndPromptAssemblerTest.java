package com.raglab.application.service.llm;

import com.raglab.application.dto.VectorSearchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LlmGatewayAndPromptAssemblerTest {

    private MockLlmClient mockClient;
    private GroundedPromptAssembler promptAssembler;

    @BeforeEach
    void setUp() {
        mockClient = new MockLlmClient();
        promptAssembler = new GroundedPromptAssembler();
    }

    @Test
    @DisplayName("GroundedPromptAssembler: Formats context chunks with boundary markers and instructions")
    void testPromptAssembly() {
        List<VectorSearchResult> chunks = List.of(
            new VectorSearchResult(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                0, "First chunk text about algorithms.", 10, Map.of(), 0.9
            ),
            new VectorSearchResult(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                1, "Second chunk text about data structures.", 10, Map.of(), 0.8
            )
        );

        String prompt = promptAssembler.buildUserPrompt("What algorithms are discussed?", chunks);

        assertTrue(prompt.contains("--- [Chunk 1] ---"));
        assertTrue(prompt.contains("First chunk text about algorithms."));
        assertTrue(prompt.contains("--- [Chunk 2] ---"));
        assertTrue(prompt.contains("Second chunk text about data structures."));
        assertTrue(prompt.contains("User Question: What algorithms are discussed?"));
    }

    @Test
    @DisplayName("MockLlmClient: Returns deterministic answer and handles custom response hooks")
    void testMockLlmGeneration() {
        LlmGenerationRequest request = new LlmGenerationRequest(
            GroundedPromptAssembler.SYSTEM_PROMPT,
            "Context Chunks:\n--- [Chunk 1] ---\nInfo\nUser Question: test",
            "mock-llm-v1",
            0.0,
            256
        );

        LlmGenerationResponse response = mockClient.generate(request);
        assertNotNull(response.content());
        assertTrue(response.content().contains("[1]"));

        // Custom canned hook
        mockClient.addCannedResponse("raft", "Raft operates by leader election [1].");
        LlmGenerationRequest raftReq = new LlmGenerationRequest(
            GroundedPromptAssembler.SYSTEM_PROMPT,
            "User Question: Tell me about Raft",
            "mock-llm-v1",
            0.0,
            256
        );

        LlmGenerationResponse raftResp = mockClient.generate(raftReq);
        assertEquals("Raft operates by leader election [1].", raftResp.content());
    }

    @Test
    @DisplayName("MockLlmClient: Simulates unavailable failure handling")
    void testMockLlmFailure() {
        mockClient.setAvailable(false);
        LlmGenerationRequest request = new LlmGenerationRequest(null, "query", null, null, null);

        assertThrows(IllegalStateException.class, () -> mockClient.generate(request));
    }
}

