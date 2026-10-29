-- ==============================================================================
-- Migration: V5__tenant_composite_foreign_keys_and_key_rotation.sql
-- Description: Phase 17 multi-tenant security hardening:
--              1. Adds dual-key rotation columns and status to tenants table
--              2. Enforces composite unique constraint on documents (id, tenant_id)
--              3. Enforces composite foreign key on document_chunks (document_id, tenant_id)
-- ==============================================================================

-- 1. Dual-key rotation and lifecycle management for tenants
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS api_key_hash_secondary VARCHAR(255);
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS secondary_expires_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE tenants ADD COLUMN IF NOT EXISTS status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE';

-- 2. Composite unique constraint on documents (id, tenant_id)
ALTER TABLE documents DROP CONSTRAINT IF EXISTS uq_documents_id_tenant;
ALTER TABLE documents ADD CONSTRAINT uq_documents_id_tenant UNIQUE (id, tenant_id);

-- 3. Replace single-column foreign key on document_chunks with composite foreign key
ALTER TABLE document_chunks DROP CONSTRAINT IF EXISTS document_chunks_document_id_fkey;
ALTER TABLE document_chunks DROP CONSTRAINT IF EXISTS fk_chunks_document_tenant;

ALTER TABLE document_chunks 
    ADD CONSTRAINT fk_chunks_document_tenant 
    FOREIGN KEY (document_id, tenant_id) 
    REFERENCES documents (id, tenant_id) 
    ON DELETE CASCADE;

-- 4. Composite index for tenant document chunk retrieval
CREATE INDEX IF NOT EXISTS idx_chunks_tenant_doc_id ON document_chunks(tenant_id, document_id, id);

