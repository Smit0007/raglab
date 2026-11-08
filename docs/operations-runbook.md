# RAGLab Production Operations & Runbook (v1.0.0)

## 1. System Architecture Overview
RAGLab is a high-throughput, multi-tenant enterprise Retrieval-Augmented Generation (RAG) platform.
- **Backend**: Spring Boot 3.3 (Java 21) Modular Monolith
- **Datastore & Vector Engine**: PostgreSQL 16 + pgvector (HNSW index, 768/512/256 dimensions)
- **High-Performance Caching Tier**: Custom RCache In-Memory Datastore over RCP (`16380`)
- **Event Streaming & Outbox**: Apache Kafka 3.7 (`raglab-kafka:9092`)
- **Frontend Portal**: Next.js 14 (TypeScript / Tailwind CSS)

---

## 2. Standard Operating Procedures (SOP)

### A. RCache Operational Management
1. **Health Verification**:
   ```bash
   # Connect via RCP ping frame:
   +PING\r\n -> +PONG\r\n
   ```
2. **Snapshot Persistence (RDB Style)**:
   ```bash
   # Trigger background snapshot:
   BGSAVE
   ```
3. **Fail-Open Behavior**:
   In the event of an RCache connection outage or network partition, Spring Boot automatically bypasses the cache and falls back to direct PostgreSQL pgvector queries, sustaining 99.99% query availability without dropping user requests.

---

## 3. Disaster Recovery (DR) & RTO/RPO Metrics
- **Target RTO (Recovery Time Objective)**: < 15 minutes.
- **Target RPO (Recovery Point Objective)**: < 1 minute (AOF fsync mode `EVERYSEC` or `ALWAYS`).

### DR Recovery Steps
1. Restore base PostgreSQL cluster from physical WAL-G / pgBackRest snapshot.
2. Replay transactional outbox table:
   ```sql
   SELECT count(*) FROM ingestion_outbox WHERE published = false;
   ```
3. Restart RCache daemon with automated snapshot (`dump.rcp`) and AOF replay.

