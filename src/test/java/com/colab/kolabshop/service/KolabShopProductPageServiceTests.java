package com.colab.kolabshop.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class KolabShopProductPageServiceTests {
    @Test
    void buildsEncodedKolabshopProductUrls() {
        KolabShopProductPageService service = new KolabShopProductPageService(
                "https://www.kolabshop.com/",
                1,
                500,
                false
        );

        assertThat(service.productUrl("1476180819"))
                .isEqualTo("https://www.kolabshop.com/shop/item.php?it_id=1476180819");
        assertThat(service.productUrl("1.09974"))
                .isEqualTo("https://www.kolabshop.com/shop/item.php?it_id=1.09974");
        assertThat(service.productUrl("K10171461 test"))
                .isEqualTo("https://www.kolabshop.com/shop/item.php?it_id=K10171461%20test");
    }

    @Test
    void extractsReadableEvidenceFromHtml() {
        KolabShopProductPageService service = new KolabShopProductPageService(
                "https://www.kolabshop.com",
                1,
                500,
                false
        );

        KolabShopProductPageService.ParsedPage page = service.parseHtml("""
                <html>
                  <head>
                    <title>Microbore Tubing &amp; Tygon</title>
                    <meta name="description" content="AAQ04091 tubing detail">
                  </head>
                  <body>
                    <script>window.secret = 'ignore';</script>
                    <h1>Microbore Tubing</h1>
                    <p>Cat.No AAQ04091, id 0.25mm, od 0.76mm</p>
                    <a href="https://www.kolabshop.com/shop/item.php?it_id=1476180819">internal</a>
                    <a href="https://www.supplier.example/product/AAQ04091">supplier</a>
                  </body>
                </html>
                """);

        assertThat(page.title()).isEqualTo("Microbore Tubing & Tygon");
        assertThat(page.metaDescription()).isEqualTo("AAQ04091 tubing detail");
        assertThat(page.bodyText())
                .contains("Microbore Tubing")
                .contains("Cat.No AAQ04091")
                .doesNotContain("window.secret");
        assertThat(page.externalLinks())
                .containsExactly("https://www.supplier.example/product/AAQ04091");
    }
}
