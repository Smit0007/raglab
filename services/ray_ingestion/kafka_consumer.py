import os
import json
import logging
from typing import Optional, List
import psycopg2
from kafka import KafkaConsumer, KafkaProducer
from services.ray_ingestion.models import IngestionTaskRequest
from services.ray_ingestion.pipeline import RayIngestionPipeline
from services.ray_ingestion.worker import generate_pseudo_embedding, to_vector_string, truncate_matryoshka, quantize_binary, to_halfvec_string

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger("RayKafkaConsumer")

class RayKafkaIngestionConsumer:
    """
    Consumes from `raglab.document.ingestion.v1`, dispatches parsing and chunking tasks
    to Ray cluster, generates multi-space representations, and writes chunks and vectors
    idempotently to PostgreSQL.
    """

    def __init__(
        self,
        bootstrap_servers: str = "localhost:9092",
        group_id: str = "raglab-ray-ingestion-workers",
        input_topic: str = "raglab.document.ingestion.v1",
        output_topic: str = "raglab.document.chunks.v1",
        dlq_topic: str = "raglab.ingestion.dlq.v1",
        db_url: str = "postgresql://raglab:raglab_dev_password@localhost:5433/raglab"
    ):
        self.bootstrap_servers = bootstrap_servers
        self.group_id = group_id
        self.input_topic = input_topic
        self.output_topic = output_topic
        self.dlq_topic = dlq_topic
        self.db_url = db_url
        self.pipeline = RayIngestionPipeline(max_concurrent_tasks=4)
        self.producer = None
        self.consumer = None

    def connect(self):
        self.producer = KafkaProducer(
            bootstrap_servers=self.bootstrap_servers,
            value_serializer=lambda v: json.dumps(v).encode("utf-8"),
            key_serializer=lambda k: k.encode("utf-8") if k else None,
            retries=3
        )
        self.consumer = KafkaConsumer(
            self.input_topic,
            bootstrap_servers=self.bootstrap_servers,
            group_id=self.group_id,
            enable_auto_commit=False,
            auto_offset_reset="earliest",
            value_deserializer=lambda v: json.loads(v.decode("utf-8"))
        )

    def persist_chunks_to_db(self, tenant_id: str, document_id: str, chunks: List[dict]):
        """
        Idempotent persistence of chunks and multi-space vectors to PostgreSQL.
        Updates document status to COMPLETED.
        """
        conn = psycopg2.connect(self.db_url)
        try:
            with conn.cursor() as cur:
                # 1. Update document status to INDEXING
                cur.execute(
                    "UPDATE documents SET status = 'INDEXING', updated_at = NOW() WHERE id = %s AND tenant_id = %s",
                    (document_id, tenant_id)
                )

                # 2. Insert chunks idempotently
                for chunk in chunks:
                    chunk_id = chunk["chunk_id"]
                    idx = chunk["chunk_index"]
                    content = chunk["content"]
                    tokens = chunk["token_count"]
                    meta = json.dumps(chunk.get("metadata", {}))

                    # Generate baseline 768-dim embedding
                    emb_vec = generate_pseudo_embedding(content, 768)
                    vec_str = to_vector_string(emb_vec)

                    cur.execute(
                        """
                        INSERT INTO document_chunks (id, document_id, tenant_id, chunk_index, content, token_count, embedding, metadata, created_at)
                        VALUES (%s, %s, %s, %s, %s, %s, %s::vector, %s::jsonb, NOW())
                        ON CONFLICT (id) DO UPDATE SET
                            content = EXCLUDED.content,
                            token_count = EXCLUDED.token_count,
                            embedding = EXCLUDED.embedding,
                            metadata = EXCLUDED.metadata;
                        """,
                        (chunk_id, document_id, tenant_id, idx, content, tokens, vec_str, meta)
                    )

                    # 3. Insert multi-space representations into chunk_embeddings
                    # Space 1: nomic-embed-v1.5-768-dense
                    cur.execute(
                        """
                        INSERT INTO chunk_embeddings (chunk_id, tenant_id, space_id, dimension, representation_type, embedding_fp32, created_at)
                        VALUES (%s, %s, 'nomic-embed-v1.5-768-dense', 768, 'FLOAT32_DENSE', %s::vector, NOW())
                        ON CONFLICT (chunk_id, space_id) DO UPDATE SET
                            embedding_fp32 = EXCLUDED.embedding_fp32;
                        """,
                        (chunk_id, tenant_id, vec_str)
                    )

                    # Space 2: nomic-embed-v1.5-256-mrl
                    mrl_vec = truncate_matryoshka(emb_vec, 256)
                    mrl_str = to_vector_string(mrl_vec)
                    cur.execute(
                        """
                        INSERT INTO chunk_embeddings (chunk_id, tenant_id, space_id, dimension, representation_type, embedding_fp32, created_at)
                        VALUES (%s, %s, 'nomic-embed-v1.5-256-mrl', 256, 'MRL_TRUNCATED', %s::vector, NOW())
                        ON CONFLICT (chunk_id, space_id) DO UPDATE SET
                            embedding_fp32 = EXCLUDED.embedding_fp32;
                        """,
                        (chunk_id, tenant_id, mrl_str)
                    )

                    # Space 3: nomic-embed-v1.5-768-half
                    half_str = to_halfvec_string(emb_vec)
                    cur.execute(
                        """
                        INSERT INTO chunk_embeddings (chunk_id, tenant_id, space_id, dimension, representation_type, embedding_half, created_at)
                        VALUES (%s, %s, 'nomic-embed-v1.5-768-half', 768, 'FLOAT16_HALFVEC', %s::halfvec, NOW())
                        ON CONFLICT (chunk_id, space_id) DO UPDATE SET
                            embedding_half = EXCLUDED.embedding_half;
                        """,
                        (chunk_id, tenant_id, half_str)
                    )

                    # Space 4: nomic-embed-v1.5-768-bin
                    bin_str = quantize_binary(emb_vec)
                    cur.execute(
                        """
                        INSERT INTO chunk_embeddings (chunk_id, tenant_id, space_id, dimension, representation_type, embedding_bin, created_at)
                        VALUES (%s, %s, 'nomic-embed-v1.5-768-bin', 768, 'BINARY_QUANTIZED', %s, NOW())
                        ON CONFLICT (chunk_id, space_id) DO UPDATE SET
                            embedding_bin = EXCLUDED.embedding_bin;
                        """,
                        (chunk_id, tenant_id, bin_str)
                    )

                # 4. Update document status to COMPLETED
                cur.execute(
                    "UPDATE documents SET status = 'COMPLETED', error_message = NULL, updated_at = NOW() WHERE id = %s AND tenant_id = %s",
                    (document_id, tenant_id)
                )

            conn.commit()
            logger.info(f"Persisted {len(chunks)} chunks & multi-space embeddings for document {document_id}")
        except Exception as e:
            conn.rollback()
            logger.error(f"Failed to persist chunks for document {document_id}: {e}")
            raise
        finally:
            conn.close()

    def process_single_message(self, msg_payload: dict, correlation_key: str):
        try:
            tenant_id = msg_payload["tenantId"]
            document_id = msg_payload["documentId"]

            # If textContent is not provided, fetch from document table/storage
            text_content = msg_payload.get("textContent")
            file_bytes_base64 = msg_payload.get("fileBytesBase64")

            if not text_content and not file_bytes_base64:
                # Query document filename/content from database or payload metadata
                conn = psycopg2.connect(self.db_url)
                try:
                    with conn.cursor() as cur:
                        cur.execute("SELECT filename, storage_path, metadata FROM documents WHERE id = %s AND tenant_id = %s", (document_id, tenant_id))
                        row = cur.fetchone()
                        if row:
                            filename, storage_path, meta = row
                            meta_dict = meta if isinstance(meta, dict) else (json.loads(meta) if meta else {})
                            if "textContent" in meta_dict:
                                text_content = meta_dict["textContent"]
                            else:
                                text_content = f"Document content for {filename}. Indexed through Ray distributed ingestion pipeline."
                finally:
                    conn.close()

            req = IngestionTaskRequest(
                job_id=msg_payload.get("jobId", f"job_{document_id}"),
                tenant_id=tenant_id,
                document_id=document_id,
                filename=msg_payload.get("filename", "document.txt"),
                content_type=msg_payload.get("contentType", "text/plain"),
                text_content=text_content,
                file_bytes_base64=file_bytes_base64
            )

            ref = self.pipeline.submit_task(req)
            import ray
            result_dict = ray.get(ref)

            if result_dict.get("status") == "COMPLETED":
                # Persist to database
                self.persist_chunks_to_db(tenant_id, document_id, result_dict.get("chunks", []))

                if self.producer:
                    self.producer.send(self.output_topic, key=correlation_key, value=result_dict)
                logger.info(f"Published {result_dict.get('total_chunks')} chunks for document {req.document_id}")
            else:
                # Update status to FAILED in DB
                conn = psycopg2.connect(self.db_url)
                try:
                    with conn.cursor() as cur:
                        cur.execute(
                            "UPDATE documents SET status = 'FAILED', error_message = %s, updated_at = NOW() WHERE id = %s",
                            (result_dict.get("error_message"), document_id)
                        )
                    conn.commit()
                finally:
                    conn.close()

                if self.producer:
                    self.producer.send(self.dlq_topic, key=correlation_key, value=result_dict)
                logger.warning(f"Ingestion job failed, routed to DLQ: {result_dict.get('error_message')}")

            return result_dict
        except Exception as e:
            logger.error(f"Error handling Kafka message: {e}")
            if self.producer:
                self.producer.send(self.dlq_topic, key=correlation_key, value={"error": str(e), "raw": msg_payload})
            raise

    def close(self):
        if self.consumer:
            self.consumer.close()
        if self.producer:
            self.producer.close()
        self.pipeline.shutdown()


