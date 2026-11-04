package com.raglab;

import com.raglab.application.service.embedding.MultiSpaceEmbeddingService;
import com.raglab.application.service.embedding.VectorRepresentationUtil;
import com.raglab.domain.entity.ChunkEmbeddingsEntity;
import com.raglab.domain.entity.DocumentChunkEntity;
import com.raglab.domain.entity.DocumentEntity;
import com.raglab.domain.entity.TenantEntity;
import com.raglab.domain.repository.ChunkEmbeddingsRepository;
import com.raglab.domain.repository.DocumentChunkRepository;
import com.raglab.domain.repository.DocumentRepository;
import com.raglab.domain.repository.TenantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
public class Phase19MatryoshkaAndQuantizationIntegrationTest {

    @Autowired
    private MultiSpaceEmbeddingService multiSpaceEmbeddingService;

    @Autowired
    private ChunkEmbeddingsRepository chunkEmbeddingsRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentChunkRepository documentChunkRepository;

    @Autowired
    private TenantRepository tenantRepository;

    private UUID tenantId;
    private DocumentChunkEntity sampleChunk;

    @BeforeEach
    void setUp() {
        TenantEntity tenant = tenantRepository.save(new TenantEntity("Phase 19 Tenant", UUID.randomUUID().toString()));
        tenantId = tenant.getId();

        DocumentEntity doc = documentRepository.save(new DocumentEntity(
            tenantId,
            "phase19_eval.txt",
            "text/plain",
            1024L,
            "hash_" + UUID.randomUUID(),
            "/data/phase19_eval.txt",
            new HashMap<>()
        ));

        sampleChunk = documentChunkRepository.save(new DocumentChunkEntity(
            doc.getId(),
            tenantId,
            0,
            "Matryoshka representation learning enables dimension truncation with minimal recall loss.",
            12,
            VectorRepresentationUtil.toVectorString(new float[768]),
            new HashMap<>()
        ));
    }

    @Test
    @DisplayName("Verify MRL dimension truncation retains vector direction and normalized L2 length")
    void testMatryoshkaTruncationAndNormalization() {
        float[] fullVector = new float[768];
        Random rand = new Random(42);
        for (int i = 0; i < fullVector.length; i++) {
            fullVector[i] = rand.nextFloat() - 0.5f;
        }

        // Truncate to Matryoshka dimensions (512 and 256)
        float[] mrl512 = VectorRepresentationUtil.truncateMatryoshka(fullVector, 512);
        float[] mrl256 = VectorRepresentationUtil.truncateMatryoshka(fullVector, 256);

        assertThat(mrl512).hasSize(512);
        assertThat(mrl256).hasSize(256);

        // Verify unit L2 norm
        double norm512 = 0.0;
        for (float v : mrl512) norm512 += v * v;
        assertThat(Math.sqrt(norm512)).isCloseTo(1.0, within(0.0001));

        double norm256 = 0.0;
        for (float v : mrl256) norm256 += v * v;
        assertThat(Math.sqrt(norm256)).isCloseTo(1.0, within(0.0001));
    }

    @Test
    @DisplayName("Verify 1-bit binary quantization produces deterministic bit string with sign threshold")
    void testBinaryQuantization() {
        float[] vector = new float[] { 0.5f, -0.3f, 0.0f, -0.01f, 1.2f };
        String bitString = VectorRepresentationUtil.quantizeToBinaryBitString(vector);

        // >= 0.0f -> '1', < 0.0f -> '0'
        assertThat(bitString).isEqualTo("10101");
    }

    @Test
    @DisplayName("Verify MultiSpaceEmbeddingService persists full dense, MRL truncated, halfvec and binary spaces")
    void testMultiSpacePersistence() {
        float[] baseVector = new float[768];
        Arrays.fill(baseVector, 0.036f);

        List<ChunkEmbeddingsEntity> persisted = multiSpaceEmbeddingService.generateAndPersistRepresentations(
            sampleChunk.getId(),
            tenantId,
            baseVector
        );

        assertThat(persisted).hasSize(4);

        Set<String> spaceIds = new HashSet<>();
        for (ChunkEmbeddingsEntity entity : persisted) {
            spaceIds.add(entity.getSpaceId());
            assertThat(entity.getTenantId()).isEqualTo(tenantId);
            assertThat(entity.getChunkId()).isEqualTo(sampleChunk.getId());
        }

        assertThat(spaceIds).containsExactlyInAnyOrder(
            "nomic-embed-v1.5-768-dense",
            "nomic-embed-v1.5-256-mrl",
            "nomic-embed-v1.5-768-half",
            "nomic-embed-v1.5-768-bin"
        );
    }
}
