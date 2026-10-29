-- V4: Add golden QA dataset support and evaluation metrics metadata
-- Supports immutable Golden QA datasets, individual test cases, and evaluation rationale/breakdowns.

CREATE TABLE golden_datasets (
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    id VARCHAR(128) NOT NULL,
    version INT NOT NULL DEFAULT 1,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    is_immutable BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, id, version)
);

CREATE INDEX idx_golden_datasets_tenant ON golden_datasets(tenant_id);

CREATE TABLE golden_qa_cases (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    dataset_id VARCHAR(128) NOT NULL,
    dataset_version INT NOT NULL DEFAULT 1,
    case_key VARCHAR(128) NOT NULL,
    question TEXT NOT NULL,
    ground_truth TEXT,
    expected_chunk_ids UUID[] DEFAULT '{}',
    metadata JSONB DEFAULT '{}'::jsonb,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_golden_qa_cases_dataset FOREIGN KEY (tenant_id, dataset_id, dataset_version)
        REFERENCES golden_datasets(tenant_id, id, version) ON DELETE CASCADE,
    CONSTRAINT uq_golden_qa_case_key UNIQUE (tenant_id, dataset_id, dataset_version, case_key)
);

CREATE INDEX idx_golden_qa_cases_dataset ON golden_qa_cases(tenant_id, dataset_id, dataset_version);
CREATE INDEX idx_golden_qa_cases_tenant ON golden_qa_cases(tenant_id);

-- Enhance evaluation_results with metrics_breakdown JSONB for rationale & per-claim verification details
ALTER TABLE evaluation_results ADD COLUMN IF NOT EXISTS metrics_breakdown JSONB DEFAULT '{}'::jsonb;
ALTER TABLE evaluation_results ADD COLUMN IF NOT EXISTS case_key VARCHAR(128);
