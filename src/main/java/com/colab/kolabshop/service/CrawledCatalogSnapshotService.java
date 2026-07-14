package com.colab.kolabshop.service;

import com.colab.kolabshop.model.CrawledCatalogProduct;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class CrawledCatalogSnapshotService {
    private static final Logger log = LoggerFactory.getLogger(CrawledCatalogSnapshotService.class);

    private final ObjectMapper objectMapper;
    private final Path snapshotPath;
    private final boolean enabled;

    public CrawledCatalogSnapshotService(
            ObjectMapper objectMapper,
            @Value("${kolab.crawler.snapshot-path:harness/data/crawled/kolabshop_experiment_products.jsonl}") String snapshotPath,
            @Value("${kolab.crawler.snapshot-enabled:true}") boolean enabled
    ) {
        this.objectMapper = objectMapper;
        this.snapshotPath = Path.of(snapshotPath);
        this.enabled = enabled;
    }

    List<CrawledCatalogProduct> loadProducts() {
        if (!enabled || !Files.exists(snapshotPath)) {
            return List.of();
        }
        try {
            List<CrawledCatalogProduct> products = new ArrayList<>();
            int lineNumber = 0;
            for (String rawLine : Files.readAllLines(snapshotPath, StandardCharsets.UTF_8)) {
                lineNumber++;
                String line = rawLine.trim();
                if (line.isBlank()) {
                    continue;
                }
                try {
                    CrawledCatalogProduct product = objectMapper.readValue(line, CrawledCatalogProduct.class);
                    if (product.usableForCatalogMerge()) {
                        products.add(product);
                    }
                } catch (JsonProcessingException exception) {
                    log.warn("Skipping malformed crawled catalog snapshot line {}: {}", lineNumber, exception.getOriginalMessage());
                }
            }
            return List.copyOf(products);
        } catch (IOException exception) {
            log.warn("Failed to read crawled catalog snapshot {}: {}", snapshotPath, exception.getMessage());
            return List.of();
        }
    }

    public Path writeProducts(Collection<CrawledCatalogProduct> products) {
        try {
            Path parent = snapshotPath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Map<String, CrawledCatalogProduct> merged = new LinkedHashMap<>();
            for (CrawledCatalogProduct product : loadProducts()) {
                merged.put(product.itemId(), product);
            }
            for (CrawledCatalogProduct product : products) {
                if (product != null && product.usableForCatalogMerge()) {
                    merged.put(product.itemId(), product);
                }
            }
            List<String> lines = new ArrayList<>();
            for (CrawledCatalogProduct product : merged.values()) {
                lines.add(objectMapper.writeValueAsString(product));
            }
            Files.write(snapshotPath, lines, StandardCharsets.UTF_8);
            return snapshotPath;
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to write crawled catalog snapshot " + snapshotPath, exception);
        }
    }
}
