package com.colab.kolabshop.service;

import com.colab.kolabshop.model.CartLine;
import com.colab.kolabshop.model.CrawledCatalogProduct;
import com.colab.kolabshop.model.InquiryExample;
import com.colab.kolabshop.model.KnowledgeBase;
import com.colab.kolabshop.model.OrderMemo;
import com.colab.kolabshop.model.Product;
import com.colab.kolabshop.model.ProductOption;
import com.colab.kolabshop.util.TextNormalizer;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class KnowledgeBaseService {
    private static final Path SQL_PATH = Path.of("코랩샵 데이터", "kolabshop_sample_dump.sql");

    private final KnowledgeBase knowledgeBase;
    private final CrawledCatalogSnapshotService crawledCatalogSnapshotService;

    public KnowledgeBaseService(SqlInsertParser parser, CrawledCatalogSnapshotService crawledCatalogSnapshotService) {
        this.crawledCatalogSnapshotService = crawledCatalogSnapshotService;
        try {
            this.knowledgeBase = load(parser);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to load Kolabshop sample data", exception);
        }
    }

    public KnowledgeBase getKnowledgeBase() {
        return knowledgeBase;
    }

    private KnowledgeBase load(SqlInsertParser parser) throws IOException {
        String rawSql = Files.readString(SQL_PATH, StandardCharsets.UTF_8);

        Map<String, String> categories = new LinkedHashMap<>();
        Map<String, String> manufacturers = new LinkedHashMap<>();
        Map<String, MutableProduct> mutableProducts = new LinkedHashMap<>();
        List<CartLine> cartLines = new ArrayList<>();
        List<OrderMemo> orderMemos = new ArrayList<>();

        for (String statement : parser.insertStatements(rawSql)) {
            SqlInsertParser.ParsedInsert insert = parser.parse(statement);
            switch (insert.tableName()) {
                case "g5_shop_manufacturer" -> loadManufacturers(insert, manufacturers);
                case "g5_shop_category" -> loadCategories(insert, categories);
                case "g5_shop_item" -> loadProducts(insert, categories, manufacturers, mutableProducts);
                case "g5_shop_item_option" -> loadOptions(insert, mutableProducts);
                case "g5_shop_cart" -> loadCartLines(insert, cartLines);
                case "g5_shop_order" -> loadOrderMemos(insert, orderMemos);
                default -> {
                }
            }
        }

        enrichFromCartLines(mutableProducts, cartLines);
        mergeCrawledProducts(crawledCatalogSnapshotService.loadProducts(), categories, mutableProducts);
        Map<String, Product> products = finalizeProducts(mutableProducts);
        List<String> sampleQuestions = buildSampleQuestions(products, cartLines);
        List<InquiryExample> examples = buildInquiryExamples(sampleQuestions, orderMemos);

        return new KnowledgeBase(products, categories, manufacturers, cartLines, orderMemos, examples, sampleQuestions);
    }

    private void loadManufacturers(SqlInsertParser.ParsedInsert insert, Map<String, String> manufacturers) {
        for (List<Object> row : insert.rows()) {
            if (row.size() >= 2) {
                manufacturers.put(stringValue(row.get(0)), stringValue(row.get(1)));
            }
        }
    }

    private void loadCategories(SqlInsertParser.ParsedInsert insert, Map<String, String> categories) {
        for (List<Object> row : insert.rows()) {
            Map<String, Object> data = rowMap(insert.columns(), row);
            categories.put(stringValue(data.get("ca_id")), stringValue(data.get("ca_name")));
        }
    }

    private void loadProducts(
            SqlInsertParser.ParsedInsert insert,
            Map<String, String> categories,
            Map<String, String> manufacturers,
            Map<String, MutableProduct> products
    ) {
        for (List<Object> row : insert.rows()) {
            Map<String, Object> data = rowMap(insert.columns(), row);
            String itemId = stringValue(data.get("it_id"));
            String categoryId = stringValue(data.get("ca_id"));
            String makerId = stringValue(data.get("it_maker"));
            products.put(itemId, new MutableProduct(
                    itemId,
                    categoryId,
                    categories.getOrDefault(categoryId, ""),
                    stringValue(data.get("it_name")),
                    manufacturers.getOrDefault(makerId, makerId),
                    stringValue(data.get("it_brand")),
                    stringValue(data.get("it_model")),
                    stringValue(data.get("it_basic")),
                    stringValue(data.get("it_explan")),
                    intValue(data.get("it_price")),
                    intValue(data.get("it_stock_qty")),
                    boolValue(data.get("it_soldout")),
                    boolValue(data.get("it_use")),
                    stringValue(data.get("it_option_subject"))
            ));
        }
    }

    private void loadOptions(SqlInsertParser.ParsedInsert insert, Map<String, MutableProduct> products) {
        for (List<Object> row : insert.rows()) {
            Map<String, Object> data = rowMap(insert.columns(), row);
            String itemId = stringValue(data.get("it_id"));
            MutableProduct product = products.get(itemId);
            if (product == null) {
                continue;
            }
            product.options.add(toOption(
                    intValue(data.get("io_no")),
                    stringValue(data.get("io_id")),
                    itemId,
                    stringValue(data.get("io_catno")),
                    stringValue(data.get("io_model")),
                    stringValue(data.get("io_description")),
                    stringValue(data.get("io_unit")),
                    intValue(data.get("io_price")),
                    intValue(data.get("io_stock_qty")),
                    boolValue(data.get("io_use"))
            ));
        }
    }

    private void loadCartLines(SqlInsertParser.ParsedInsert insert, List<CartLine> cartLines) {
        for (List<Object> row : insert.rows()) {
            Map<String, Object> data = rowMap(insert.columns(), row);
            cartLines.add(new CartLine(
                    intValue(data.get("ct_id")),
                    stringValue(data.get("od_id")),
                    stringValue(data.get("it_id")),
                    stringValue(data.get("it_name")),
                    stringValue(data.get("ct_catno")),
                    stringValue(data.get("ct_model")),
                    stringValue(data.get("ct_description")),
                    stringValue(data.get("ct_unit")),
                    intValue(data.get("ct_qty")),
                    intValue(data.get("io_price")),
                    stringValue(data.get("ct_status"))
            ));
        }
    }

    private void loadOrderMemos(SqlInsertParser.ParsedInsert insert, List<OrderMemo> orderMemos) {
        for (List<Object> row : insert.rows()) {
            Map<String, Object> data = rowMap(insert.columns(), row);
            orderMemos.add(new OrderMemo(
                    stringValue(data.get("od_id")),
                    stringValue(data.get("mb_id")),
                    stringValue(data.get("od_status")),
                    stringValue(data.get("od_settle_case")),
                    stringValue(data.get("od_memo")),
                    intValue(data.get("od_receipt_price")),
                    intValue(data.get("od_cart_count"))
            ));
        }
    }

    private void enrichFromCartLines(Map<String, MutableProduct> products, List<CartLine> cartLines) {
        Map<String, Integer> popularity = new LinkedHashMap<>();
        for (CartLine line : cartLines) {
            popularity.merge(line.itemId(), line.quantity(), Integer::sum);
            MutableProduct product = products.computeIfAbsent(line.itemId(), itemId -> new MutableProduct(
                    itemId,
                    "",
                    "",
                    line.itemName(),
                    "",
                    "",
                    nonBlank(line.model(), line.catno()),
                    line.description(),
                    "",
                    line.price(),
                    0,
                    false,
                    true,
                    "cart-derived"
            ));
            String optionKey = optionKey(line.catno(), line.model(), line.description());
            boolean hasOption = product.options.stream()
                    .anyMatch(option -> optionKey(option.catno(), option.model(), option.description()).equals(optionKey));
            if (!hasOption && !optionKey.equals("||")) {
                product.options.add(toOption(
                        -line.cartId(),
                        "cart-" + line.cartId(),
                        line.itemId(),
                        line.catno(),
                        line.model(),
                        line.description(),
                        line.unit(),
                        line.price(),
                        0,
                        true
                ));
            }
        }
        for (Map.Entry<String, Integer> entry : popularity.entrySet()) {
            MutableProduct product = products.get(entry.getKey());
            if (product != null) {
                product.popularity = entry.getValue();
            }
        }
    }

    private void mergeCrawledProducts(
            List<CrawledCatalogProduct> crawledProducts,
            Map<String, String> categories,
            Map<String, MutableProduct> products
    ) {
        for (CrawledCatalogProduct crawled : crawledProducts) {
            if (crawled == null || !crawled.usableForCatalogMerge()) {
                continue;
            }
            String categoryId = nonBlank(crawled.categoryId(), "crawl:" + stableToken(crawled.categoryName()));
            String categoryName = nonBlank(crawled.categoryName(), "코랩샵 크롤링 보강");
            categories.putIfAbsent(categoryId, categoryName);

            MutableProduct existing = products.get(crawled.itemId());
            MutableProduct merged = existing == null
                    ? new MutableProduct(
                    crawled.itemId(),
                    categoryId,
                    categoryName,
                    crawled.productName(),
                    crawled.maker(),
                    crawled.brand(),
                    crawled.model(),
                    crawled.summary(),
                    crawledDescription(crawled),
                    0,
                    0,
                    false,
                    true,
                    "crawled-options",
                    "kolabshop_partial_crawl",
                    crawled.sourceUrl(),
                    crawled.contentHash()
            )
                    : mergedProduct(existing, crawled, categoryId, categoryName);

            copyOptions(existing, merged);
            mergeCrawledOptions(crawled, merged);
            products.put(crawled.itemId(), merged);
        }
    }

    private MutableProduct mergedProduct(
            MutableProduct existing,
            CrawledCatalogProduct crawled,
            String categoryId,
            String categoryName
    ) {
        return new MutableProduct(
                existing.itemId,
                nonBlank(existing.categoryId, categoryId),
                nonBlank(existing.categoryName, categoryName),
                nonBlank(existing.name, crawled.productName()),
                nonBlank(existing.maker, crawled.maker()),
                nonBlank(existing.brand, crawled.brand()),
                nonBlank(existing.model, crawled.model()),
                nonBlank(existing.basic, crawled.summary()),
                mergeDescription(existing.explanation, crawledDescription(crawled)),
                existing.price,
                existing.stockQty,
                existing.soldOut,
                existing.active,
                existing.optionSubject,
                mergeSourceTypes(existing.sourceType, "kolabshop_partial_crawl"),
                nonBlank(existing.sourceUrl, crawled.sourceUrl()),
                nonBlank(existing.sourceContentHash, crawled.contentHash())
        );
    }

    private void copyOptions(MutableProduct existing, MutableProduct merged) {
        if (existing != null) {
            merged.options.addAll(existing.options);
            merged.popularity = existing.popularity;
        }
    }

    private void mergeCrawledOptions(CrawledCatalogProduct crawled, MutableProduct product) {
        Set<String> optionKeys = new LinkedHashSet<>();
        for (ProductOption option : product.options) {
            optionKeys.add(optionKey(option.catno(), option.model(), option.description()));
        }
        for (CrawledCatalogProduct.CrawledCatalogOption option : crawled.options()) {
            if (option == null || !option.usableForRecommendation()) {
                continue;
            }
            String optionKey = optionKey(option.catNo(), option.model(), option.description());
            if (optionKey.equals("||") || !optionKeys.add(optionKey)) {
                continue;
            }
            product.options.add(toOption(
                    100_000 + Math.max(1, option.optionNo()),
                    nonBlank(option.optionId(), option.catNo()),
                    crawled.itemId(),
                    option.catNo(),
                    option.model(),
                    option.description(),
                    option.unit(),
                    0,
                    0,
                    true
            ));
        }
    }

    private String crawledDescription(CrawledCatalogProduct crawled) {
        return join(
                "코랩샵 크롤링 보강 출처: " + crawled.sourceUrl(),
                crawled.summary(),
                crawled.description()
        );
    }

    private String mergeDescription(String existing, String crawled) {
        String current = stringValue(existing).trim();
        String addition = stringValue(crawled).trim();
        if (addition.isBlank() || current.contains(addition)) {
            return current;
        }
        if (current.isBlank()) {
            return addition;
        }
        return current + "\n\n" + addition;
    }

    private String mergeSourceTypes(String existing, String addition) {
        LinkedHashSet<String> sourceTypes = new LinkedHashSet<>();
        for (String value : stringValue(existing).split("\\+")) {
            if (!value.isBlank()) {
                sourceTypes.add(value.trim());
            }
        }
        if (!stringValue(addition).isBlank()) {
            sourceTypes.add(addition.trim());
        }
        return sourceTypes.isEmpty() ? "kolab_sample_sql" : String.join("+", sourceTypes);
    }

    private Map<String, Product> finalizeProducts(Map<String, MutableProduct> mutableProducts) {
        Map<String, Product> products = new LinkedHashMap<>();
        for (MutableProduct source : mutableProducts.values()) {
            List<String> optionTexts = new ArrayList<>();
            Set<String> optionTokens = new LinkedHashSet<>();
            for (ProductOption option : source.options) {
                optionTexts.add(option.normalizedText());
                optionTokens.addAll(option.tokens());
            }

            String nameText = join(source.name, source.model);
            String bodyText = join(
                    source.categoryName,
                    source.maker,
                    source.brand,
                    source.basic,
                    source.explanation,
                    source.optionSubject,
                    String.join(" ", optionTexts)
            );
            String identifierText = TextNormalizer.normalize(join(
                    source.itemId,
                    source.model,
                    source.options.stream().map(ProductOption::catno).toList(),
                    source.options.stream().map(ProductOption::model).toList()
            ));

            Set<String> nameTokens = TextNormalizer.tokenSet(nameText);
            Set<String> bodyTokens = TextNormalizer.tokenSet(bodyText);
            Set<String> allTokens = new LinkedHashSet<>();
            allTokens.addAll(nameTokens);
            allTokens.addAll(bodyTokens);
            allTokens.addAll(optionTokens);
            allTokens.addAll(TextNormalizer.tokenSet(identifierText));

            Product product = new Product(
                    source.itemId,
                    source.categoryId,
                    source.categoryName,
                    source.name,
                    source.maker,
                    source.brand,
                    source.model,
                    source.basic,
                    source.explanation,
                    source.price,
                    source.stockQty,
                    source.soldOut,
                    source.active,
                    source.optionSubject,
                    source.popularity,
                    List.copyOf(source.options),
                    TextNormalizer.normalize(nameText),
                    TextNormalizer.normalize(join(nameText, bodyText)),
                    identifierText,
                    Set.copyOf(nameTokens),
                    Set.copyOf(bodyTokens),
                    Set.copyOf(allTokens),
                    source.sourceType,
                    source.sourceUrl,
                    source.sourceContentHash
            );
            products.put(product.itemId(), product);
        }
        return products;
    }

    private List<InquiryExample> buildInquiryExamples(List<String> sampleQuestions, List<OrderMemo> orderMemos) {
        List<InquiryExample> examples = new ArrayList<>();
        for (String question : sampleQuestions) {
            examples.add(new InquiryExample(
                    "kolab_sample_data",
                    question,
                    TextNormalizer.normalize(question),
                    TextNormalizer.tokenSet(question)
            ));
        }
        for (OrderMemo memo : orderMemos) {
            String memoText = memo.memo().trim();
            if (!memoText.isEmpty()) {
                examples.add(new InquiryExample(
                        "order_memo",
                        memoText,
                        TextNormalizer.normalize(memoText),
                        TextNormalizer.tokenSet(memoText)
                ));
            }
        }
        return examples;
    }

    private List<String> buildSampleQuestions(Map<String, Product> products, List<CartLine> cartLines) {
        List<SampleLine> samples = sampleLines(products, cartLines);
        List<String> questions = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        addSampleQuestion(questions, seen, quoteRequest(samples, 0));
        addSampleQuestion(questions, seen, purchaseProcedureRequest(samples, 1));
        addSampleQuestion(questions, seen, specBlockRequest(samples, 2));
        addSampleQuestion(questions, seen, productNumberRequest(samples, 3));
        addSampleQuestion(questions, seen, totalPriceRequest(samples, 4));
        addSampleQuestion(questions, seen, simpleProductNumberRequest(samples, 5));
        addSampleQuestion(questions, seen, multiProductRequest(samples, 6, 3));
        addSampleQuestion(questions, seen, kolabLinkRequest(samples, 9));
        addSampleQuestion(questions, seen, sampleAndMoqRequest(samples, 10, 5));
        addSampleQuestion(questions, seen, classQuoteRequest(samples, 15, 2));
        return List.copyOf(questions);
    }

    private List<SampleLine> sampleLines(Map<String, Product> products, List<CartLine> cartLines) {
        List<SampleLine> samples = new ArrayList<>();
        Set<String> usedItemIds = new LinkedHashSet<>();
        for (CartLine line : cartLines) {
            Product product = products.get(line.itemId());
            String itemName = nonBlank(line.itemName(), product == null ? "" : product.name()).trim();
            String identifier = nonBlank(line.model(), nonBlank(line.catno(), line.itemId())).trim();
            if (itemName.isBlank() || identifier.isBlank()) {
                continue;
            }
            if (!usedItemIds.add(line.itemId())) {
                continue;
            }
            int quantity = Math.max(1, line.quantity());
            samples.add(new SampleLine(line.itemId(), itemName, identifier, quantity));
            if (samples.size() >= 24) {
                break;
            }
        }
        return List.copyOf(samples);
    }

    private String quoteRequest(List<SampleLine> samples, int index) {
        SampleLine sample = sample(samples, index);
        return "%s 상품(%s) 견적 관련하여 문의드립니다.%n해당 상품 견적서 받을 수 있을지 문의드립니다. 재고와 납기도 함께 확인 부탁드립니다."
                .formatted(sample.identifier(), sample.shortName());
    }

    private String purchaseProcedureRequest(List<SampleLine> samples, int index) {
        SampleLine sample = sample(samples, index);
        return "구매 진행 시 절차가 어떻게 되는지, 세금계산서 발행이 가능한지 궁금합니다. 예시로 %s (%s) 제품 %d개 구매 가능할까요?"
                .formatted(sample.shortName(), sample.identifier(), sample.quantity());
    }

    private String specBlockRequest(List<SampleLine> samples, int index) {
        SampleLine sample = sample(samples, index);
        return """
                제품명: %s
                모델/카탈로그번호: %s
                수량: %d개

                안녕하세요. 위 제품 구매 가능 여부와 견적 확인 부탁드립니다.
                """.formatted(sample.name(), sample.identifier(), sample.quantity()).trim();
    }

    private String productNumberRequest(List<SampleLine> samples, int index) {
        SampleLine sample = sample(samples, index);
        return """
                제품 번호 : %s
                제품 내용 : [견적문의] %s
                제품 수량 : %d
                """.formatted(sample.itemId(), sample.name(), sample.quantity()).trim();
    }

    private String totalPriceRequest(List<SampleLine> samples, int index) {
        SampleLine sample = sample(samples, index);
        return """
                제품번호 %s

                %s (%s) %d개를 구매하려고 합니다. %d개 구매시 개당 가격과 전체 가격을 회신주시면 감사하겠습니다.
                """.formatted(sample.itemId(), sample.name(), sample.identifier(), sample.quantity(), sample.quantity()).trim();
    }

    private String simpleProductNumberRequest(List<SampleLine> samples, int index) {
        SampleLine sample = sample(samples, index);
        return """
                제품 번호 : %s
                제품 내용 : [견적문의] %s
                """.formatted(sample.itemId(), sample.name()).trim();
    }

    private String multiProductRequest(List<SampleLine> samples, int startIndex, int count) {
        List<String> blocks = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            SampleLine sample = sample(samples, startIndex + index);
            blocks.add("""
                    제품 번호 : %s
                    제품 내용 : [견적문의] %s (%s)
                    제품 수량 : %d
                    """.formatted(sample.itemId(), sample.name(), sample.identifier(), sample.quantity()).trim());
        }
        return String.join("%n=====================================================%n".formatted(), blocks);
    }

    private String kolabLinkRequest(List<SampleLine> samples, int index) {
        SampleLine sample = sample(samples, index);
        return """
                https://www.kolabshop.com/shop/item.php?it_id=%s

                위 주소에 있는 %s 제품 구매 가능 여부 문의드립니다.
                수량은 %d개이며 세금계산서 발행 가능 유무와 비용도 함께 확인 부탁드립니다.
                """.formatted(sample.itemId(), sample.shortName(), sample.quantity()).trim();
    }

    private String sampleAndMoqRequest(List<SampleLine> samples, int startIndex, int count) {
        List<String> itemLines = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            SampleLine sample = sample(samples, startIndex + index);
            itemLines.add("- %s (%s)".formatted(sample.shortName(), sample.identifier()));
        }
        return """
                실험 준비를 위해 아래 품목에 대해 샘플 제공 가능 여부 및 최소 주문 수량(MOQ, 최소 구매 포장단위)을 확인하고자 합니다.

                %s

                (1) 각 품목 샘플(소량) 제공 가능 여부
                (2) 샘플 제공이 어렵다면 각 품목의 MOQ
                (3) 각 품목의 재고 보유 여부 및 납기
                (4) 견적 기준: 부가세 포함/별도, 배송비 포함 여부
                가능하시다면 위 품목을 한 번에 묶음 구매 가능한지도 함께 안내 부탁드립니다.
                """.formatted(String.join("\n", itemLines)).trim();
    }

    private String classQuoteRequest(List<SampleLine> samples, int startIndex, int count) {
        List<String> itemLines = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            SampleLine sample = sample(samples, startIndex + index);
            itemLines.add("%d. %s, %s (%d개)".formatted(index + 1, sample.shortName(), sample.identifier(), sample.quantity()));
        }
        return """
                수업에 필요한 실험 물품 주문 전 견적서 요청드립니다.
                %s
                이와 같이 각 품목에 대한 견적서 요청드립니다.
                """.formatted(String.join("\n", itemLines)).trim();
    }

    private SampleLine sample(List<SampleLine> samples, int index) {
        if (samples.isEmpty()) {
            return new SampleLine("sample", "코랩샵 샘플 상품", "sample", 1);
        }
        return samples.get(index % samples.size());
    }

    private void addSampleQuestion(List<String> questions, Set<String> seen, String question) {
        String normalized = TextNormalizer.normalize(question);
        if (!normalized.isBlank() && seen.add(normalized)) {
            questions.add(question);
        }
    }

    private String shorten(String text, int maxLength) {
        String value = stringValue(text).trim();
        return value.length() <= maxLength ? value : value.substring(0, maxLength - 1) + "...";
    }

    private record SampleLine(String itemId, String name, String identifier, int quantity) {
        private String shortName() {
            return name.length() <= 60 ? name : name.substring(0, 59) + "...";
        }
    }

    private ProductOption toOption(
            int optionNo,
            String optionId,
            String itemId,
            String catno,
            String model,
            String description,
            String unit,
            int price,
            int stockQty,
            boolean active
    ) {
        String text = join(catno, model, description, unit);
        return new ProductOption(
                optionNo,
                optionId,
                itemId,
                catno,
                model,
                description,
                unit,
                price,
                stockQty,
                active,
                TextNormalizer.normalize(text),
                TextNormalizer.tokenSet(text)
        );
    }

    private Map<String, Object> rowMap(List<String> columns, List<Object> row) {
        Map<String, Object> data = new LinkedHashMap<>();
        for (int index = 0; index < columns.size(); index++) {
            data.put(columns.get(index), index < row.size() ? row.get(index) : null);
        }
        return data;
    }

    private String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private int intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(stringValue(value));
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private boolean boolValue(Object value) {
        return intValue(value) != 0;
    }

    private String nonBlank(String primary, String fallback) {
        return primary == null || primary.isBlank() ? stringValue(fallback) : primary;
    }

    private String optionKey(String catno, String model, String description) {
        return stringValue(catno).trim() + "|" + stringValue(model).trim() + "|" + stringValue(description).trim();
    }

    private String stableToken(String text) {
        String normalized = TextNormalizer.normalize(text).replaceAll("[^a-z0-9가-힣]+", "-");
        return normalized.isBlank() ? "uncategorized" : normalized;
    }

    private String join(Object... values) {
        List<String> parts = new ArrayList<>();
        for (Object value : values) {
            if (value instanceof Collection<?> collection) {
                for (Object item : collection) {
                    addNonBlank(parts, item);
                }
            } else {
                addNonBlank(parts, value);
            }
        }
        return String.join(" ", parts);
    }

    private void addNonBlank(List<String> parts, Object value) {
        String text = stringValue(value);
        if (!text.isBlank()) {
            parts.add(text);
        }
    }

    private static class MutableProduct {
        private final String itemId;
        private final String categoryId;
        private final String categoryName;
        private final String name;
        private final String maker;
        private final String brand;
        private final String model;
        private final String basic;
        private final String explanation;
        private final int price;
        private final int stockQty;
        private final boolean soldOut;
        private final boolean active;
        private final String optionSubject;
        private final String sourceType;
        private final String sourceUrl;
        private final String sourceContentHash;
        private final List<ProductOption> options = new ArrayList<>();
        private int popularity;

        private MutableProduct(
                String itemId,
                String categoryId,
                String categoryName,
                String name,
                String maker,
                String brand,
                String model,
                String basic,
                String explanation,
                int price,
                int stockQty,
                boolean soldOut,
                boolean active,
                String optionSubject
        ) {
            this(
                    itemId,
                    categoryId,
                    categoryName,
                    name,
                    maker,
                    brand,
                    model,
                    basic,
                    explanation,
                    price,
                    stockQty,
                    soldOut,
                    active,
                    optionSubject,
                    "kolab_sample_sql",
                    "",
                    ""
            );
        }

        private MutableProduct(
                String itemId,
                String categoryId,
                String categoryName,
                String name,
                String maker,
                String brand,
                String model,
                String basic,
                String explanation,
                int price,
                int stockQty,
                boolean soldOut,
                boolean active,
                String optionSubject,
                String sourceType,
                String sourceUrl,
                String sourceContentHash
        ) {
            this.itemId = itemId;
            this.categoryId = categoryId;
            this.categoryName = categoryName;
            this.name = name;
            this.maker = maker;
            this.brand = brand;
            this.model = model;
            this.basic = basic;
            this.explanation = explanation;
            this.price = price;
            this.stockQty = stockQty;
            this.soldOut = soldOut;
            this.active = active;
            this.optionSubject = optionSubject;
            this.sourceType = sourceType;
            this.sourceUrl = sourceUrl;
            this.sourceContentHash = sourceContentHash;
        }
    }
}
