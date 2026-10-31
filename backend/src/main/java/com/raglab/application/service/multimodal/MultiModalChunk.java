package com.raglab.application.service.multimodal;

import java.util.UUID;

/**
 * Multi-modal RAG chunk representation supporting visual figures, tables, and audio transcripts.
 */
public record MultiModalChunk(
    UUID chunkId,
    UUID documentId,
    ModalType modalType,
    String textContent,
    String mediaUri,
    float[] visualEmbedding
) {
    public enum ModalType {
        TEXT,
        IMAGE,
        DIAGRAM,
        AUDIO_TRANSCRIPT
    }
}

