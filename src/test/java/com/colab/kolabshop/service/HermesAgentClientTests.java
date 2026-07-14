package com.colab.kolabshop.service;

import com.colab.kolabshop.service.SupplierDirectoryService.SupplierProfile;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HermesAgentClientTests {
    @Test
    void includesLklabOrderIframeHint() {
        HermesAgentClient client = new HermesAgentClient(
                new ObjectMapper(),
                true,
                "http://127.0.0.1:8642/v1",
                "test-key",
                180,
                2000,
                8,
                15000,
                60000,
                20000
        );

        List<String> hints = client.siteHints(new SupplierProfile(
                "lklab",
                "엘케이랩코리아",
                "https://www.lklab.com/",
                List.of("lklab.com"),
                "031-573-4952 / info@lklab.com",
                true,
                List.of("lklab", "엘케이랩"),
                List.of("https://www.lklab.com/"),
                List.of(
                        "Product-specific option, price, stock, and planned-stock rows are loaded in iframe name/id product_order.",
                        "If product_order is present, open or inspect its src, usually /product/product_info_order_job.asp?g_no={g_no}.",
                        "For LKLab order rows, extract Cat.No, Model, Price(VAT별도), 재고, and 예정재고 from the matching row.",
                        "Stock labels such as 본사 and 공장 are item-specific evidence; include them in stock_text with 예정재고 when visible.",
                        "Price labels such as 소비자가 and VAT별도 are item-specific evidence; include them in price_text."
                )
        ));

        String joined = String.join("\n", hints);
        assertThat(joined)
                .contains("product_order")
                .contains("product_info_order_job.asp")
                .contains("Cat.No")
                .contains("본사")
                .contains("예정재고")
                .contains("소비자가");
    }

    @Test
    void includesNavimroProductCodeHint() {
        HermesAgentClient client = new HermesAgentClient(
                new ObjectMapper(),
                true,
                "http://127.0.0.1:8642/v1",
                "test-key",
                180,
                2000,
                8,
                15000,
                60000,
                20000
        );

        List<String> hints = client.siteHints(new SupplierProfile(
                "navimro",
                "NaviMRO",
                "https://www.navimro.com/",
                List.of("navimro.com"),
                "https://www.navimro.com/customer/customerMain",
                true,
                List.of("navimro", "나비엠알오"),
                List.of("https://www.navimro.com/p/{cat_no}/"),
                List.of(
                        "NaviMRO product detail pages use product code URLs like /p/{cat_no}.",
                        "Match the visible 상품코드 and model text against the requested Cat.No or model.",
                        "Extract item-specific dispatch or shipping text such as 오늘 출하, 출하예정일, or 당일출하 into lead_time_text.",
                        "Extract 판매가 and VAT 포함가 into price_text when visible."
                )
        ));

        String joined = String.join("\n", hints);
        assertThat(joined)
                .contains("/p/{cat_no}")
                .contains("상품코드")
                .contains("출하")
                .contains("판매가");
    }
}
