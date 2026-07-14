package com.colab.kolabshop.service;

import com.colab.kolabshop.model.KnowledgeBase;
import com.colab.kolabshop.model.Product;
import com.colab.kolabshop.model.ProductOption;
import com.colab.kolabshop.model.RecommendationChunk;
import com.colab.kolabshop.model.RecommendationDocument;
import com.colab.kolabshop.model.VectorSearchHit;
import com.colab.kolabshop.util.TextNormalizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class RecommendationIndexingService {
    private final RecommendationEmbeddingService embeddingService;
    private final RecommendationVectorStore vectorStore;
    private final List<RecommendationDocument> documents;
    private final Map<String, RecommendationDocument> documentsById;
    private final List<RecommendationChunk> chunks;
    private final Map<String, List<RecommendationChunk>> chunksByDocId;
    private final String indexVersion;
    private final int chunkMaxChars;
    private final int chunkOverlapChars;

    public RecommendationIndexingService(
            KnowledgeBaseService knowledgeBaseService,
            RecommendationEmbeddingService embeddingService,
            RecommendationVectorStore vectorStore,
            @Value("${kolab.rag.chunk.max-chars:900}") int chunkMaxChars,
            @Value("${kolab.rag.chunk.overlap-chars:120}") int chunkOverlapChars
    ) {
        this.embeddingService = embeddingService;
        this.vectorStore = vectorStore;
        this.chunkMaxChars = clamp(chunkMaxChars, 240, 4000);
        this.chunkOverlapChars = clamp(chunkOverlapChars, 0, this.chunkMaxChars / 2);
        this.documents = buildDocuments(knowledgeBaseService.getKnowledgeBase());
        this.documentsById = indexDocuments(documents);
        this.chunks = buildChunks(documents);
        this.chunksByDocId = indexChunks(chunks);
        this.indexVersion = indexVersion(chunks);
        this.vectorStore.upsertAll(chunks, indexVersion);
    }

    public List<RecommendationDocument> documents() {
        return documents;
    }

    public List<RecommendationDocument> optionDocuments() {
        return documents.stream()
                .filter(RecommendationDocument::optionDocument)
                .toList();
    }

    public List<RecommendationChunk> chunks() {
        return chunks;
    }

    public Optional<RecommendationDocument> documentById(String docId) {
        return Optional.ofNullable(documentsById.get(safe(docId)));
    }

    public List<RecommendationChunk> chunksForDocument(String docId) {
        return chunksByDocId.getOrDefault(safe(docId), List.of());
    }

    public int chunkCount() {
        return chunks.size();
    }

    public String embeddingModel() {
        return embeddingService.modelId();
    }

    public int embeddingDimensions() {
        return embeddingService.dimensions();
    }

    public String vectorStoreType() {
        return vectorStore.storeType();
    }

    public int vectorRecordCount() {
        return vectorStore.count();
    }

    public String indexVersion() {
        return indexVersion;
    }

    public int chunkMaxChars() {
        return chunkMaxChars;
    }

    public int chunkOverlapChars() {
        return chunkOverlapChars;
    }

    public int reindexVectorStore() {
        vectorStore.upsertAll(chunks, indexVersion);
        return vectorStore.count();
    }

    public List<VectorSearchHit> vectorSearch(double[] queryEmbedding, int limit) {
        return vectorStore.search(queryEmbedding, limit);
    }

    public List<RecommendationDocument> documentsForItem(String itemId) {
        String normalizedItemId = safe(itemId);
        if (normalizedItemId.isBlank()) {
            return List.of();
        }
        return documents.stream()
                .filter(document -> document.itemId().equals(normalizedItemId))
                .toList();
    }

    private List<RecommendationDocument> buildDocuments(KnowledgeBase knowledgeBase) {
        List<RecommendationDocument> built = new ArrayList<>();
        Set<String> seenHashes = new LinkedHashSet<>();
        for (Product product : knowledgeBase.products().values()) {
            if (!product.active() || product.itemId().isBlank()) {
                continue;
            }
            for (ProductOption option : product.options()) {
                if (!option.active()) {
                    continue;
                }
                RecommendationDocument document = optionDocument(product, option);
                if (seenHashes.add(document.docId() + ":" + document.contentHash())) {
                    built.add(document);
                }
            }
            RecommendationDocument productDocument = productDocument(product);
            if (seenHashes.add(productDocument.docId() + ":" + productDocument.contentHash())) {
                built.add(productDocument);
            }
        }
        return List.copyOf(built);
    }

    private String indexVersion(List<RecommendationChunk> chunks) {
        StringBuilder builder = new StringBuilder(embeddingService.modelId())
                .append(':')
                .append(embeddingService.dimensions())
                .append(":chunk=")
                .append(chunkMaxChars)
                .append(":overlap=")
                .append(chunkOverlapChars)
                .append('\n');
        for (RecommendationChunk chunk : chunks) {
            builder.append(chunk.chunkId())
                    .append(':')
                    .append(chunk.contentHash())
                    .append('\n');
        }
        return contentHash(builder.toString()).substring(0, 16);
    }

    private Map<String, RecommendationDocument> indexDocuments(List<RecommendationDocument> documents) {
        Map<String, RecommendationDocument> indexed = new LinkedHashMap<>();
        for (RecommendationDocument document : documents) {
            indexed.put(document.docId(), document);
        }
        return Collections.unmodifiableMap(indexed);
    }

    private Map<String, List<RecommendationChunk>> indexChunks(List<RecommendationChunk> chunks) {
        Map<String, List<RecommendationChunk>> grouped = new LinkedHashMap<>();
        for (RecommendationChunk chunk : chunks) {
            grouped.computeIfAbsent(chunk.docId(), ignored -> new ArrayList<>()).add(chunk);
        }
        Map<String, List<RecommendationChunk>> copied = new LinkedHashMap<>();
        grouped.forEach((docId, docChunks) -> copied.put(docId, List.copyOf(docChunks)));
        return Collections.unmodifiableMap(copied);
    }

    private List<RecommendationChunk> buildChunks(List<RecommendationDocument> documents) {
        List<RecommendationChunk> built = new ArrayList<>();
        Set<String> seenChunks = new LinkedHashSet<>();
        for (RecommendationDocument document : documents) {
            List<ChunkSeed> seeds = chunkSeeds(document);
            for (int index = 0; index < seeds.size(); index++) {
                ChunkSeed seed = seeds.get(index);
                String content = safe(seed.content());
                if (content.isBlank()) {
                    continue;
                }
                String contentHash = contentHash(content);
                String chunkId = document.docId() + "#chunk:" + (index + 1) + ":" + seed.chunkType();
                if (!seenChunks.add(chunkId + ":" + contentHash)) {
                    continue;
                }
                built.add(new RecommendationChunk(
                        chunkId,
                        document.docId(),
                        document.docType(),
                        seed.chunkType(),
                        document.itemId(),
                        document.optionId(),
                        document.catNo(),
                        document.model(),
                        document.categoryId(),
                        document.categoryName(),
                        document.maker(),
                        document.brand(),
                        document.sourceType(),
                        content,
                        contentHash,
                        TextNormalizer.normalize(content),
                        TextNormalizer.tokenSet(join(content, document.identifierText())),
                        embeddingService.modelId(),
                        embeddingService.dimensions(),
                        embeddingService.embed(content)
                ));
            }
        }
        return List.copyOf(built);
    }

    private List<ChunkSeed> chunkSeeds(RecommendationDocument document) {
        List<ChunkSeed> seeds = new ArrayList<>();
        if (document.optionDocument()) {
            seeds.add(new ChunkSeed("option_identity", identityContent(document)));
            seeds.add(new ChunkSeed("option_specs", optionSpecsContent(document)));
            seeds.addAll(contextChunks(document.content()));
            return List.copyOf(seeds);
        }
        seeds.add(new ChunkSeed("product_identity", identityContent(document)));
        seeds.addAll(contextChunks(document.content()));
        return List.copyOf(seeds);
    }

    private List<ChunkSeed> contextChunks(String content) {
        String clean = safe(content);
        if (clean.length() <= chunkMaxChars) {
            return List.of(new ChunkSeed("product_context", clean));
        }
        List<ChunkSeed> chunks = new ArrayList<>();
        int cursor = 0;
        while (cursor < clean.length()) {
            int end = Math.min(clean.length(), cursor + chunkMaxChars);
            int boundary = clean.lastIndexOf('\n', end);
            if (boundary > cursor + chunkMaxChars / 2) {
                end = boundary;
            }
            String chunk = clean.substring(cursor, end).trim();
            if (!chunk.isBlank()) {
                chunks.add(new ChunkSeed("product_context", chunk));
            }
            if (end >= clean.length()) {
                break;
            }
            cursor = Math.max(end - chunkOverlapChars, cursor + 1);
        }
        return List.copyOf(chunks);
    }

    private String identityContent(RecommendationDocument document) {
        List<String> lines = new ArrayList<>();
        addLine(lines, "문서유형", document.docType());
        addLine(lines, "상품명", document.productName());
        addLine(lines, "상품ID", document.itemId());
        addLine(lines, "옵션ID", document.optionId());
        addLine(lines, "Cat.No", document.catNo());
        addLine(lines, "모델", document.model());
        addLine(lines, "카테고리ID", document.categoryId());
        addLine(lines, "카테고리", document.categoryName());
        addLine(lines, "제조사", document.maker());
        addLine(lines, "브랜드", document.brand());
        addLine(lines, "옵션 설명", document.optionDescription());
        addLine(lines, "단위", document.unit());
        return String.join("\n", lines);
    }

    private String optionSpecsContent(RecommendationDocument document) {
        List<String> lines = new ArrayList<>();
        addLine(lines, "문서유형", document.docType());
        addLine(lines, "상품명", document.productName());
        addLine(lines, "Cat.No", document.catNo());
        addLine(lines, "모델", document.model());
        addLine(lines, "옵션 설명", document.optionDescription());
        addLine(lines, "단위", document.unit());
        addLine(lines, "확인 필요", "멸균 여부, 포장 단위, 장비 호환성, 실제 재고, 납기, 견적 조건");
        return String.join("\n", lines);
    }

    private RecommendationDocument optionDocument(Product product, ProductOption option) {
        String optionId = safe(option.optionId()).isBlank()
                ? String.valueOf(option.optionNo())
                : safe(option.optionId());
        String content = stableContent(
                "option_document",
                product,
                optionId,
                option.catno(),
                option.model(),
                option.description(),
                option.unit()
        );
        String identifierText = TextNormalizer.normalize(join(
                product.itemId(),
                product.model(),
                optionId,
                option.catno(),
                option.model()
        ));
        List<String> identifiers = normalizedIdentifiers(
                product.itemId(),
                product.model(),
                optionId,
                option.catno(),
                option.model()
        );
        return new RecommendationDocument(
                "option:" + product.itemId() + ":" + option.optionNo() + ":" + stableId(optionId, option.catno(), option.model(), option.description()),
                "option_document",
                product.itemId(),
                optionId,
                option.catno(),
                option.model(),
                product.name(),
                product.categoryId(),
                product.categoryName(),
                product.maker(),
                product.brand(),
                option.description(),
                option.unit(),
                content,
                contentHash(content),
                product.sourceType(),
                TextNormalizer.normalize(content),
                TextNormalizer.normalize(product.name()),
                identifierText,
                identifiers,
                TextNormalizer.tokenSet(join(content, identifierText)),
                option.price() > 0 ? option.price() : product.price(),
                option.stockQty(),
                product.soldOut() || option.stockQty() <= 0,
                product.popularity()
        );
    }

    private RecommendationDocument productDocument(Product product) {
        String content = stableContent("product_document", product, "", "", product.model(), "", "");
        String identifierText = TextNormalizer.normalize(join(product.itemId(), product.model()));
        List<String> identifiers = normalizedIdentifiers(product.itemId(), product.model());
        return new RecommendationDocument(
                "product:" + product.itemId(),
                "product_document",
                product.itemId(),
                "",
                "",
                product.model(),
                product.name(),
                product.categoryId(),
                product.categoryName(),
                product.maker(),
                product.brand(),
                "",
                "",
                content,
                contentHash(content),
                product.sourceType(),
                TextNormalizer.normalize(content),
                TextNormalizer.normalize(product.name()),
                identifierText,
                identifiers,
                TextNormalizer.tokenSet(join(content, identifierText)),
                product.price(),
                product.stockQty(),
                product.soldOut() || product.stockQty() <= 0,
                product.popularity()
        );
    }

    private String stableContent(
            String docType,
            Product product,
            String optionId,
            String catNo,
            String optionModel,
            String optionDescription,
            String unit
    ) {
        List<String> lines = new ArrayList<>();
        addLine(lines, "문서유형", docType);
        addLine(lines, "상품명", product.name());
        addLine(lines, "상품ID", product.itemId());
        addLine(lines, "옵션ID", optionId);
        addLine(lines, "Cat.No", catNo);
        addLine(lines, "모델", firstNonBlank(optionModel, product.model()));
        addLine(lines, "카테고리ID", product.categoryId());
        addLine(lines, "카테고리", product.categoryName());
        addLine(lines, "제조사", product.maker());
        addLine(lines, "브랜드", product.brand());
        addLine(lines, "옵션 설명", optionDescription);
        addLine(lines, "단위", unit);
        addLine(lines, "상품 요약", product.basic());
        addLine(lines, "상품 설명", cleanDescription(product.explanation()));
        addLine(lines, "출처URL", product.sourceUrl());
        addLine(lines, "확인 필요", "멸균 여부, 포장 단위, 장비 호환성, 실제 재고, 납기, 견적 조건");
        return String.join("\n", lines);
    }

    private void addLine(List<String> lines, String key, String value) {
        String clean = safe(value);
        if (!clean.isBlank()) {
            lines.add(key + ": " + clean);
        }
    }

    private String cleanDescription(String value) {
        return safe(value)
                .replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private List<String> normalizedIdentifiers(String... values) {
        LinkedHashSet<String> identifiers = new LinkedHashSet<>();
        for (String value : values) {
            String normalized = TextNormalizer.normalize(value);
            if (!normalized.isBlank()) {
                identifiers.add(normalized);
            }
        }
        return List.copyOf(identifiers);
    }

    private String stableId(String... values) {
        for (String value : values) {
            String normalized = TextNormalizer.normalize(value).replaceAll("[^a-z0-9가-힣._-]+", "-");
            if (!normalized.isBlank()) {
                return normalized;
            }
        }
        return "unknown";
    }

    private String contentHash(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 digest unavailable", exception);
        }
    }

    private String join(Object... values) {
        List<String> parts = new ArrayList<>();
        for (Object value : values) {
            if (value instanceof Iterable<?> iterable) {
                for (Object item : iterable) {
                    addPart(parts, item);
                }
            } else {
                addPart(parts, value);
            }
        }
        return String.join(" ", parts);
    }

    private void addPart(List<String> parts, Object value) {
        String clean = safe(value == null ? "" : String.valueOf(value));
        if (!clean.isBlank()) {
            parts.add(clean);
        }
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            String clean = safe(value);
            if (!clean.isBlank()) {
                return clean;
            }
        }
        return "";
    }

    private String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private record ChunkSeed(String chunkType, String content) {
    }
}
