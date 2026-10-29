-- V6: Hierarchical parent-child document chunk relationships
ALTER TABLE document_chunks
    ADD COLUMN IF NOT EXISTS parent_chunk_id UUID REFERENCES document_chunks(id) ON DELETE CASCADE,
    ADD COLUMN IF NOT EXISTS hierarchy_level INT NOT NULL DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_document_chunks_parent_id ON document_chunks(parent_chunk_id);

