package com.colab.kolabshop.service;

import com.colab.kolabshop.model.RecommendationChunk;
import com.colab.kolabshop.model.VectorSearchHit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

@Service
public class JdbcRecommendationVectorStore implements RecommendationVectorStore {
    private static final String STORE_TYPE = "jdbc-h2-vector";

    private final JdbcTemplate jdbcTemplate;
    private volatile String currentIndexVersion = "";

    public JdbcRecommendationVectorStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void upsertAll(List<RecommendationChunk> chunks, String indexVersion) {
        ensureSchema();
        String cleanIndexVersion = safe(indexVersion);
        Timestamp indexedAt = Timestamp.from(Instant.now());
        for (RecommendationChunk chunk : chunks) {
            jdbcTemplate.update("""
                            MERGE INTO recommendation_vector_chunks (
                                chunk_id,
                                doc_id,
                                doc_type,
                                chunk_type,
                                item_id,
                                option_id,
                                cat_no,
                                model,
                                category_id,
                                category_name,
                                maker,
                                brand,
                                source_type,
                                content_hash,
                                embedding_model,
                                embedding_dimension,
                                vector_blob,
                                index_version,
                                indexed_at
                            ) KEY(chunk_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                    chunk.chunkId(),
                    chunk.docId(),
                    chunk.docType(),
                    chunk.chunkType(),
                    chunk.itemId(),
                    chunk.optionId(),
                    chunk.catNo(),
                    chunk.model(),
                    chunk.categoryId(),
                    chunk.categoryName(),
                    chunk.maker(),
                    chunk.brand(),
                    chunk.sourceType(),
                    chunk.contentHash(),
                    chunk.embeddingModel(),
                    chunk.embeddingDimension(),
                    encode(chunk.embedding()),
                    cleanIndexVersion,
                    indexedAt
            );
        }
        currentIndexVersion = cleanIndexVersion;
    }

    @Override
    public List<VectorSearchHit> search(double[] queryEmbedding, int limit) {
        ensureSchema();
        if (queryEmbedding == null || queryEmbedding.length == 0) {
            return List.of();
        }
        return jdbcTemplate.query("""
                        SELECT chunk_id, embedding_dimension, vector_blob
                        FROM recommendation_vector_chunks
                        WHERE embedding_dimension = ?
                        """,
                (rs, rowNum) -> new VectorSearchHit(
                        rs.getString("chunk_id"),
                        cosineSimilarity(queryEmbedding, decode(rs.getBytes("vector_blob"), rs.getInt("embedding_dimension")))
                ),
                queryEmbedding.length
        ).stream()
                .filter(hit -> hit.similarity() > 0)
                .sorted(Comparator.comparingDouble(VectorSearchHit::similarity).reversed())
                .limit(Math.max(1, limit))
                .toList();
    }

    @Override
    public int count() {
        ensureSchema();
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM recommendation_vector_chunks", Integer.class);
        return count == null ? 0 : count;
    }

    @Override
    public String storeType() {
        return STORE_TYPE;
    }

    @Override
    public String indexVersion() {
        if (!currentIndexVersion.isBlank()) {
            return currentIndexVersion;
        }
        ensureSchema();
        String version = jdbcTemplate.query("""
                        SELECT index_version
                        FROM recommendation_vector_chunks
                        WHERE index_version <> ''
                        ORDER BY indexed_at DESC
                        LIMIT 1
                        """,
                resultSet -> resultSet.next() ? safe(resultSet.getString("index_version")) : ""
        );
        currentIndexVersion = version;
        return version;
    }

    private void ensureSchema() {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS recommendation_vector_chunks (
                    chunk_id VARCHAR(512) PRIMARY KEY,
                    doc_id VARCHAR(512) NOT NULL,
                    doc_type VARCHAR(64) NOT NULL,
                    chunk_type VARCHAR(64) NOT NULL,
                    item_id VARCHAR(64) NOT NULL,
                    option_id VARCHAR(128) NOT NULL,
                    cat_no VARCHAR(255) NOT NULL,
                    model VARCHAR(255) NOT NULL,
                    category_id VARCHAR(64) NOT NULL,
                    category_name VARCHAR(255) NOT NULL,
                    maker VARCHAR(255) NOT NULL,
                    brand VARCHAR(255) NOT NULL,
                    source_type VARCHAR(128) NOT NULL,
                    content_hash VARCHAR(128) NOT NULL,
                    embedding_model VARCHAR(128) NOT NULL,
                    embedding_dimension INT NOT NULL,
                    vector_blob BYTEA NOT NULL,
                    index_version VARCHAR(128) NOT NULL,
                    indexed_at TIMESTAMP NOT NULL
                )
                """);
        jdbcTemplate.execute("""
                CREATE INDEX IF NOT EXISTS idx_recommendation_vector_chunks_doc
                ON recommendation_vector_chunks(doc_id)
                """);
        jdbcTemplate.execute("""
                CREATE INDEX IF NOT EXISTS idx_recommendation_vector_chunks_item
                ON recommendation_vector_chunks(item_id)
                """);
    }

    private byte[] encode(double[] vector) {
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * Double.BYTES);
        for (double value : vector) {
            buffer.putDouble(value);
        }
        return buffer.array();
    }

    private double[] decode(byte[] bytes, int dimension) {
        if (bytes == null || bytes.length != dimension * Double.BYTES) {
            return new double[0];
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        double[] vector = new double[dimension];
        for (int index = 0; index < dimension; index++) {
            vector[index] = buffer.getDouble();
        }
        return vector;
    }

    private double cosineSimilarity(double[] left, double[] right) {
        if (left.length == 0 || right.length == 0 || left.length != right.length) {
            return 0.0;
        }
        double dot = 0.0;
        double leftNorm = 0.0;
        double rightNorm = 0.0;
        for (int index = 0; index < left.length; index++) {
            dot += left[index] * right[index];
            leftNorm += left[index] * left[index];
            rightNorm += right[index] * right[index];
        }
        if (leftNorm == 0.0 || rightNorm == 0.0) {
            return 0.0;
        }
        return dot / (Math.sqrt(leftNorm) * Math.sqrt(rightNorm));
    }

    private String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
