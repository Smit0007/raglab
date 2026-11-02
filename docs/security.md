# RAGLab: Multi-Tenant Security & Governance Specification
## Phase 17: Multi-Tenant Security Hardening Blueprint

---

## 1. Security Overview & Tenant Trust Boundaries

RAGLab enforces multi-tenant defense-in-depth across authentication, authorization, data isolation, and asynchronous processing. 

### Core Architectural Principle: Sole Server Authority
- **Authenticated Server Authority**: Tenant identity is established **solely** on the server by verifying credentials via `ApiKeyAuthenticationFilter`.
- **Client Assertion Deprecation**: Client-supplied headers (`X-Tenant-ID`) or request payload fields (`tenantId`) **never** establish tenant identity. If provided by a client or upstream gateway, they act solely as assertion checks. Any mismatch against the authenticated principal fails closed with `403 Forbidden`.
- **Fail-Closed Policy**: Any request to protected endpoints missing authenticated tenant context is rejected with `401 Unauthorized`.

---

## 2. API-Key Lifecycle & Credential Architecture

### A. Key Generation & Entropy
- Keys are generated with 256 bits of cryptographic entropy:
  $$\text{Key} = \text{raglab\_live\_} + \text{Base64URL}(\text{SecureRandom}(32))$$
- Keys are returned **strictly once** in the HTTPS response during tenant provisioning. They are never logged, echoed, or stored in plaintext.

### B. Storage & Validation
- Database stores only `api_key_hash = SHA-256(raw_key)`.
- Key validation uses constant-time string comparison (`MessageDigest.isEqual`) to eliminate timing side-channel attacks.
- Supports key-prefix indexing (`key_prefix = raw_key[0..15]`) for indexed lookups before constant-time hash verification.

### C. Rotation & Revocation
- `tenants` schema supports dual-key rotation (`api_key_hash_primary`, `api_key_hash_secondary`).
- Rotation transitions the primary hash to secondary with an expiration timestamp, issuing a new primary key with zero downtime.
- Revocation immediately transitions status to `REVOKED` or nulls the corresponding hash, denying subsequent requests on the next execution cycle.

### D. Development & Seed Tenant Isolation
- Seed development tenant (`00000000-0000-0000-0000-000000000001` with hash `default_dev_key_hash_001`) is restricted to development.
- In production profile (`prod`), startup validation asserts that known development hashes are not active; startup aborts with `IllegalStateException` if insecure development keys are detected.

---

## 3. Environment Strategy & Profile Isolation

- **Production Profiles (`prod`, `default`)**:
  - API authentication is mandatory across all `/api/v1/**` endpoints.
  - Anonymous access is strictly prohibited (only `/actuator/health` and `/actuator/info` are public).
  - No master bypass flag (such as `enforce-api-key=false`) is permitted in production code paths.
- **Test Context (`test-no-auth`)**:
  - Isolated exclusively to `@Profile("test-no-auth")`.
  - Injects a synthetic mock `TenantPrincipal` into Spring Security's context for unit/slice testing without live database lookups.
  - Safety guardrail: Context refuses to initialize if active profiles contain `prod`.

---

## 4. Multi-Tenant Database Isolation

### A. Repository & Query Scoping
Every database read, update, join, and delete query must explicitly include `tenant_id`:
1. **Document Chunks**:
   - `findByIdAndTenantId(UUID id, UUID tenantId)`
   - `findAllByTenantIdAndDocumentIdOrderByChunkIndexAsc(UUID tenantId, UUID documentId)`
   - `deleteByIdAndTenantId(UUID id, UUID tenantId)`
   - Zero unscoped `findById` or `findAllByDocumentId` lookups.
2. **Documents**:
   - `findByIdAndTenantId(UUID id, UUID tenantId)` on all document detail queries, status updates, metadata updates, and deletions.
3. **Evaluation Datasets, Runs, & Results**:
   - `ExperimentRunRepository.findByIdAndTenantId(UUID id, UUID tenantId)`
   - `EvaluationResultRepository` queries enforce join on `experiment_runs.tenant_id = :tenantId`.
4. **Vector & Lexical Search**:
   - `DocumentChunkRepository.findSimilarChunks`: `WHERE c.tenant_id = :tenantId`.
   - `DocumentChunkRepository.findLexicalChunks`: `WHERE c.tenant_id = :tenantId`.
   - Native SQL queries must never accept unparameterized tenant inputs.

### B. Composite Database Constraints (Migration `V5`)
To enforce relational integrity at the PostgreSQL engine level:
```sql
-- Composite unique constraint on parent documents table
ALTER TABLE documents 
    ADD CONSTRAINT uq_documents_id_tenant UNIQUE (id, tenant_id);

-- Composite foreign key on document_chunks preventing cross-tenant document assignment
ALTER TABLE document_chunks 
    DROP CONSTRAINT IF EXISTS document_chunks_document_id_fkey;

ALTER TABLE document_chunks 
    ADD CONSTRAINT fk_chunks_document_tenant 
    FOREIGN KEY (document_id, tenant_id) 
    REFERENCES documents (id, tenant_id) 
    ON DELETE CASCADE;

-- Indexing for multi-tenant query optimization
CREATE INDEX IF NOT EXISTS idx_chunks_tenant_doc_id 
    ON document_chunks (tenant_id, document_id, id);
```

---

## 5. Cache Namespacing & RCache Isolation

### A. Deterministic Hashed Parameter Key Construction
RCache keys must never expose plaintext query text, prompt strings, or PII. All retrieval-affecting parameters are bound into the key:
$$\text{Key} = \text{rag:query:}\{\text{tenantId}\}:\{\text{strategy}\}:\{\text{modelAlias}\}:\{\text{topK}\}:\{\text{minScoreInt}\}:\{\text{SHA256}(\text{normalizedQuery})\}$$

Example:
`rag:query:c93b6e82-3d5f-4221-a1bf-59424df61b0a:HYBRID_RRF:llama3:5:0:8f4a13e2d...`

- **Model Parameter**: Included whenever model-generated completions or citations are cached.
- **Normalization**: Queries are trimmed and lowercased before computing the SHA-256 digest.

### B. Invalidation Semantics
- On document upload, modification, or deletion for a tenant:
  - Associated tenant query cache entries are invalidated or tenant cache generation version (`rag:tenant:{tenantId}:v`) is incremented.
  - Standard time-to-live (TTL = 3600s) guarantees automatic eviction of stale entries.

---

## 6. Asynchronous Processing & Kafka Pipeline Hardening

### A. Trusted Envelope Contract
- `IngestionOutboxRelay` produces self-contained immutable envelopes (`DocumentIngestionJobMessage`):
  - Fields: `jobId`, `tenantId`, `documentId`, `storagePath`, `fileHashSha256`, `timestamp`.
  - Kafka record key set to `tenantId.toString()` for partition-level tenant affinity.

### B. Consumer Verification & Dead-Letter Queue (DLQ)
- `DocumentIngestionKafkaConsumer` executes bidirectional validation:
  1. Inspects `msg.tenantId()` and `msg.documentId()`.
  2. Queries `documentRepository.findByIdAndTenantId(msg.documentId(), msg.tenantId())`.
  3. **Verification Match**: Transitions status to `PROCESSING` and dispatches parsing.
  4. **Verification Failure (Tenant Mismatch or Missing Doc)**:
     - Emits security warning log: `SECURITY_ALERT: Tenant mismatch in ingestion message: msgTenant={}, docId={}`.
     - Routes envelope to Dead-Letter Queue topic `raglab.ingestion.dlq.v1` with error header `TENANT_INTEGRITY_MISMATCH`.
     - Acknowledges consumer offset to prevent poison-pill partition blocking.
     - Performs **zero** database status mutations.
- **Thread Context**: Does not rely on `ThreadLocal` context surviving asynchronous worker thread-pool boundaries; context is explicitly reconstituted from validated message payloads.

---

## 7. Security Verification Test Matrix

```
========================================================================================================================
Test ID | Category          | Target Component           | Scenario / Attack Vector             | Expected Outcome
========================================================================================================================
ST-01   | Authentication    | POST /api/v1/query         | Missing API key credentials          | 401 Unauthorized
ST-02   | Authentication    | GET /api/v1/documents      | Malformed or invalid API key         | 401 Unauthorized
ST-03   | Key Lifecycle     | POST /api/v1/query         | Revoked API key                      | 401 Unauthorized
ST-04   | Key Lifecycle     | POST /api/v1/query         | Rotated key (secondary in grace)     | 200 OK
ST-05   | Key Lifecycle     | POST /api/v1/query         | Secondary key after revocation       | 401 Unauthorized
ST-06   | Authority Guard   | POST /api/v1/query         | Key=TenantA, Header X-Tenant-ID=B    | 403 Forbidden (mismatch)
ST-07   | Authority Guard   | POST /api/v1/query         | Key=TenantA, Body tenantId=B         | 403 Forbidden (mismatch)
ST-08   | Authority Guard   | POST /api/v1/query         | Key=TenantA, no header or body id    | 200 OK (scoped to Tenant A)
ST-09   | Document Isolation| GET /api/v1/documents/{idB}| Tenant A requests Tenant B document  | 404 Not Found
ST-10   | Document Isolation| DELETE /api/v1/docs/{idB}  | Tenant A deletes Tenant B document   | 404 Not Found (B untouched)
ST-11   | Chunk Isolation   | GET /api/v1/chunks/{idB}   | Tenant A requests Tenant B chunk     | 404 Not Found
ST-12   | Chunk Isolation   | PUT /api/v1/chunks/{idB}   | Tenant A updates Tenant B embedding  | 404 Not Found (B untouched)
ST-13   | Chunk Isolation   | GET /chunks/document/{idB} | Tenant A lists chunks for Doc B      | 404 Not Found
ST-14   | Retrieval Boundary| POST /api/v1/search/vector | Tenant A vector search on B's text   | 0 results from Tenant B
ST-15   | Retrieval Boundary| POST /api/v1/query (HYBRID)| Tenant A lexical search on B's text  | 0 results from Tenant B
ST-16   | Retrieval Boundary| POST /api/v1/query (RRF)   | Tenant A hybrid RRF on B's data      | 0 citations from Tenant B
ST-17   | Eval Isolation    | GET /evaluations/runs/{idB} | Tenant A requests Tenant B run status| 404 Not Found
ST-18   | Eval Isolation    | GET /eval/runs/{idB}/results| Tenant A requests Tenant B results   | 404 Not Found
ST-19   | Cache Isolation   | RCache GET / PUT           | Identical query from Tenant A and B  | 2 isolated hashed keys in RCache
ST-20   | Cache Parameter   | RCache GET / PUT           | Same query with DENSE vs HYBRID_RRF   | Distinct cache keys; no bleed
ST-21   | Async Validation  | Ingestion Kafka Consumer    | Message with docB_id and tenantId=A  | Message sent to DLQ; doc status unmutated
ST-22   | DB Constraint     | SQL INSERT into chunks     | Insert chunk(tenantB, docA)          | PostgreSQL raises FK violation
ST-23   | Profile Guard     | Application Boot in 'prod'  | Active seed dev hash detected        | ApplicationContext fails to start
========================================================================================================================
```

---

## 8. Implementation Sequencing

1. **Stage 1: Relational Multi-Tenant Integrity (Migration `V5`)**
   - Apply composite constraints on `documents` and `document_chunks`.
2. **Stage 2: Core Authentication Infrastructure**
   - Implement `ApiKeyAuthenticationFilter`, `TenantAuthenticationToken`, and `TenantContextHolder`.
   - Update `SecurityConfig` to require authenticated tenant principals for `/api/v1/**`.
3. **Stage 3: Repository & Service-Level Hardening**
   - Refactor `DocumentRepository`, `DocumentChunkRepository`, `EvaluationResultRepository` to enforce `(id, tenantId)` scoping.
   - Refactor `DocumentChunkService`, `DocumentService`, `RagRetrievalService`, `GenerativeEvaluationRunner`.
4. **Stage 4: Controller Reconciliation & Fail-Closed Guardrails**
   - Refactor all controllers (`DocumentController`, `DocumentChunkController`, `QueryController`, `VectorSearchController`, `EvaluationController`).
   - Validate client assertions against `TenantContextHolder.getRequiredTenantId()`.
5. **Stage 5: RCache & Asynchronous Pipeline Hardening**
   - Deploy SHA-256 hashed parameterized cache keys in `RagRetrievalService`.
   - Deploy tenant cross-verification and DLQ routing in `DocumentIngestionKafkaConsumer`.
6. **Stage 6: Multi-Tenant Security Verification Suite**
   - Implement and execute integration tests verifying all 23 security test cases.
