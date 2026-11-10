# RAGLab Production Deployment & Operations Guide

## 1. Architecture Overview & Zero-Redis Invariant

RAGLab is a high-performance enterprise Retrieval-Augmented Generation (RAG) platform consisting of:
- **raglab-backend**: Spring Boot 3.3.4 (Java 21+) modular monolith providing hybrid search (dense pgvector + sparse tsvector RRF), tenant isolation, and Google Gemini SDK integration.
- **raglab-rcache**: Custom standalone in-memory datastore communicating over the RCP (RCache Protocol) binary format. **Strict Zero-Redis Invariant**: Redis servers, Redis clients, Lettuce, and Jedis are strictly forbidden and absent from dependencies.
- **frontend**: Next.js 14 / TypeScript React web client.
- **Data tier**: PostgreSQL 16 with pgvector extension, Apache Kafka for distributed asynchronous document ingestion events, and Ray ingestion workers.

---

## 2. Kubernetes Deployment via Helm

### Prerequisites
- Kubernetes cluster (v1.28+)
- Helm 3.10+
- StorageClass supporting `ReadWriteOnce` persistent volumes
- Kubernetes secrets for database and LLM API keys

### Chart Structure
The chart is located at `deploy/helm/raglab` and contains:
- `templates/backend-deployment.yaml`: Backend pods with Actuator health probes (`/actuator/health/liveness`, `/actuator/health/readiness`), resource limits, and secrets injection.
- `templates/backend-service.yaml`: ClusterIP service exposing ports 8080 (REST) and 8081 (Actuator metrics).
- `templates/rcache-statefulset.yaml`: 3-replica StatefulSet with dedicated PVC storage volume claims (`/data/rcache`).
- `templates/rcache-service.yaml`: Headless ClusterIP service for stable DNS peer addressing.
- `templates/frontend-deployment-service.yaml`: Next.js web application deployment and ClusterIP service.
- `templates/configmap-secret.yaml`: Base ConfigMaps and Kubernetes Opaque secrets.

### Validation Commands
```bash
# Lint the Helm chart
helm lint deploy/helm/raglab

# Render manifests locally
helm template raglab deploy/helm/raglab --values deploy/helm/raglab/values.yaml
```

### Installation
```bash
# Create dedicated namespace
kubectl create namespace raglab

# Install or upgrade release
helm upgrade --install raglab deploy/helm/raglab \
  --namespace raglab \
  --set secrets.googleApiKey="YOUR_GEMINI_API_KEY" \
  --set postgresql.auth.password="YOUR_POSTGRES_PASSWORD"
```

### Verification
```bash
# Check pod rollout
kubectl get pods -n raglab -w

# Check PVC bindings
kubectl get pvc -n raglab

# Verify RCache replication StatefulSet
kubectl get statefulset -n raglab
```

---

## 3. Local Docker Compose Deployment (Standalone/Dev)

For local development or environments without active Kubernetes clusters:

```bash
# Start infrastructure containers
docker run -d --name raglab-postgres -p 5433:5432 -e POSTGRES_PASSWORD=postgres -e POSTGRES_DB=raglab pgvector/pgvector:pg16
docker run -d --name raglab-kafka -p 9092:9092 apache/kafka:3.8.0

# Start RCache Server
mvn -pl rcache exec:java -Dexec.mainClass="com.raglab.rcache.RCacheApplication" -Dexec.args="16380"

# Start Backend Server
mvn -pl backend spring-boot:run

# Start Next.js Frontend
cd frontend && npm run dev
```

---

## 4. Disaster Recovery & Replication

- **Replication Architecture**: Primary-replica streaming over TCP using binary opcode `0x07` (`REPLICATE_SLOT`).
- **Failover**: Secondary nodes automatically promote upon leader lease timeout without split-brain via epoch leases.
- **Automated Drill**: Run `python scripts/backup_and_recovery_drill.py` to trigger snapshot creation, service kill, and verification.
  - Achieved RTO: 2.42s.
  - Achieved RPO: < 1.0s.

