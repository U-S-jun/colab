package com.colab.kolabshop.service;

import com.colab.kolabshop.model.CrawledCatalogProduct;
import com.colab.kolabshop.model.RecommendationChunk;
import com.colab.kolabshop.model.RecommendationDocument;
import com.colab.kolabshop.model.VectorSearchHit;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KolabShopCatalogCrawlerServiceTests {
    @TempDir
    private Path tempDir;

    @Test
    void discoversItemLinksWithoutFollowingSearchUrls() {
        KolabShopCatalogCrawlerService crawler = crawler();

        List<String> ids = crawler.discoverItemIds("""
                <a href="/shop/item.php?it_id=1477911319">stir bar</a>
                <a href="https://www.kolabshop.com/shop/item.php?it_id=K11180306&amp;ca_id=302030">cylinder</a>
                <a href="/shop/search.php?q=stirrer&amp;it_id=bad">search</a>
                <a href="/bbs/search.php?q=bad">bbs search</a>
                """);

        assertThat(ids).containsExactly("1477911319", "K11180306");
    }

    @Test
    void discoversScopedCategoryAndPaginationLinks() {
        KolabShopCatalogCrawlerService crawler = crawler();
        String html = """
                <a href="/shop/list.php?ca_id=7010">filters</a>
                <a href="/shop/list.php?ca_id=701010">membrane filters</a>
                <a href="/shop/list.php?ca_id=801020">gloves</a>
                <a href="/shop/search.php?ca_id=7010">search</a>
                <nav>
                  <a href="/shop/list.php?&amp;ca_id=7010&amp;page=2">2</a>
                  <a href="/shop/list.php?&amp;ca_id=7010&amp;page=3">3</a>
                  <a href="/shop/list.php?&amp;ca_id=7010&amp;page=9">9</a>
                  <a href="/shop/list.php?&amp;ca_id=801020&amp;page=2">other</a>
                </nav>
                """;

        assertThat(crawler.discoverCategoryIds(html))
                .containsExactly("7010", "701010", "801020");
        assertThat(crawler.discoverPaginationUrls(html, "7010"))
                .containsExactly(
                        "https://www.kolabshop.com/shop/list.php?&ca_id=7010&page=2",
                        "https://www.kolabshop.com/shop/list.php?&ca_id=7010&page=3"
                );
    }

    @Test
    void parsesKolabshopItemPageIntoStableCrawledProduct() {
        KolabShopCatalogCrawlerService crawler = crawler();

        CrawledCatalogProduct product = crawler.parseProductPage(
                new KolabShopCatalogCrawlerService.ProductSeed(
                        "1477911319",
                        "https://www.kolabshop.com/shop/item.php?it_id=1477911319",
                        "104050",
                        "Hot plate & Magnetic Stirrer"
                ),
                """
                        <html>
                          <head>
                            <title>마그네틱/스핀바 &gt; Octagonal Shaped, Magnetic Stir Bar / 팔면체형마그네틱바 | 코랩샵</title>
                            <meta name="description" content="PTFE coated magnetic stir bar">
                          </head>
                          <body>
                            <a href="/shop/search.php?q=ignore">ignore</a>
                            <table>
                              <tr><th>제품번호</th><th>Model</th><th>제품설명</th><th>Unit/규격</th><th>가격</th></tr>
                              <tr><td>M01-450-439</td><td>1.541</td><td>1. Stir Bar Octagonal Snaped Φ8.0 x L41mm</td><td>1/EA</td><td>소비자가 : 5,060원</td></tr>
                            </table>
                            <p>※ 환율 및 제조사 가격 정책에 따라 가격이 변경될 수 있습니다.</p>
                            <p>Octagonal Shaped Magnetic Stir Bar / 팔면체형 마그네틱 바</p>
                            <p>● PTFE coated ● 내열온도 : -200~280℃</p>
                          </body>
                        </html>
                        """,
                Instant.parse("2026-07-06T00:00:00Z")
        );

        assertThat(product.itemId()).isEqualTo("1477911319");
        assertThat(product.productName()).contains("Octagonal Shaped");
        assertThat(product.categoryName()).contains("마그네틱/스핀바");
        assertThat(product.summary()).isEqualTo("PTFE coated magnetic stir bar");
        assertThat(product.description())
                .contains("PTFE coated")
                .contains("내열온도");
        assertThat(product.contentHash()).isNotBlank();
        assertThat(product.options())
                .singleElement()
                .satisfies(option -> {
                    assertThat(option.optionId()).isEqualTo("M01-450-439");
                    assertThat(option.catNo()).isEqualTo("M01-450-439");
                    assertThat(option.model()).isEqualTo("1.541");
                    assertThat(option.description()).contains("Φ8.0 x L41mm");
                    assertThat(option.unit()).isEqualTo("1/EA");
                    assertThat(option.observedPrice()).isEqualTo(5060);
                });
    }

    @Test
    void mergesCrawledSnapshotIntoKnowledgeBaseAndRagDocuments() {
        CrawledCatalogSnapshotService snapshotService = new CrawledCatalogSnapshotService(
                new ObjectMapper(),
                tempDir.resolve("crawled.jsonl").toString(),
                true
        );
        snapshotService.writeProducts(List.of(new CrawledCatalogProduct(
                "crawl-test-001",
                "https://www.kolabshop.com/shop/item.php?it_id=crawl-test-001",
                "702010",
                "튜브/튜빙",
                "Autoclave Tubing / 멸균 가능 튜빙",
                "",
                "",
                "AT-50",
                "고온 멸균 가능한 실험용 튜빙",
                "실험 장비 연결용 튜빙. Autoclave 가능, 내열 121℃.",
                "Autoclave Tubing AT-50 10M/ROLL",
                "hash-crawl-test-001",
                "2026-07-06T00:00:00Z",
                List.of(new CrawledCatalogProduct.CrawledCatalogOption(
                        1,
                        "AT-50-10M",
                        "AT-50-10M",
                        "AT-50",
                        "Autoclave Tubing 10M Roll",
                        "10M/ROLL",
                        22000,
                        List.of()
                )),
                List.of()
        )));

        KnowledgeBaseService knowledgeBaseService = new KnowledgeBaseService(new SqlInsertParser(), snapshotService);
        RecommendationIndexingService indexingService = new RecommendationIndexingService(
                knowledgeBaseService,
                new RecommendationEmbeddingService("local-hash-token-v1", 128),
                new InMemoryVectorStore(),
                900,
                120
        );

        assertThat(knowledgeBaseService.getKnowledgeBase().products())
                .containsKey("crawl-test-001");
        assertThat(indexingService.documentsForItem("crawl-test-001"))
                .isNotEmpty()
                .allSatisfy(document -> {
                    assertThat(document.sourceType()).isEqualTo("kolabshop_partial_crawl");
                    assertThat(document.content()).contains("코랩샵 크롤링 보강 출처");
                });
        assertThat(indexingService.optionDocuments())
                .anySatisfy(document -> {
                    assertThat(document.itemId()).isEqualTo("crawl-test-001");
                    assertThat(document.optionId()).isEqualTo("AT-50-10M");
                    assertThat(document.price()).isZero();
                    assertThat(document.stockQty()).isZero();
                    assertThat(document.soldOut()).isTrue();
                });
    }

    private KolabShopCatalogCrawlerService crawler() {
        return new KolabShopCatalogCrawlerService(
                new KolabShopProductPageService("https://www.kolabshop.com", 1, 2000, false),
                new CrawledCatalogSnapshotService(new ObjectMapper(), tempDir.resolve("unused.jsonl").toString(), false),
                Clock.fixed(Instant.parse("2026-07-06T00:00:00Z"), ZoneOffset.UTC),
                "https://www.kolabshop.com",
                true,
                10,
                3,
                1,
                List.of("70"),
                "KolabshopExperimentCrawlerTest/0.1"
        );
    }

    private static final class InMemoryVectorStore implements RecommendationVectorStore {
        private final List<RecommendationChunk> chunks = new ArrayList<>();
        private String indexVersion = "";

        @Override
        public void upsertAll(List<RecommendationChunk> chunks, String indexVersion) {
            this.chunks.clear();
            this.chunks.addAll(chunks);
            this.indexVersion = indexVersion;
        }

        @Override
        public List<VectorSearchHit> search(double[] queryEmbedding, int limit) {
            return List.of();
        }

        @Override
        public int count() {
            return chunks.size();
        }

        @Override
        public String storeType() {
            return "test-vector-store";
        }

        @Override
        public String indexVersion() {
            return indexVersion;
        }
    }
}
