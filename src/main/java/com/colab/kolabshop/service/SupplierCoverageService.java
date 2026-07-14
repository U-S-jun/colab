package com.colab.kolabshop.service;

import com.colab.kolabshop.model.Product;
import com.colab.kolabshop.service.SupplierDirectoryService.SupplierProfile;
import com.colab.kolabshop.service.SupplierDirectoryService.SupplierResolution;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class SupplierCoverageService {
    private final KnowledgeBaseService knowledgeBaseService;
    private final SupplierDirectoryService supplierDirectoryService;

    public SupplierCoverageService(
            KnowledgeBaseService knowledgeBaseService,
            SupplierDirectoryService supplierDirectoryService
    ) {
        this.knowledgeBaseService = knowledgeBaseService;
        this.supplierDirectoryService = supplierDirectoryService;
    }

    public Map<String, Object> sampleCoverage() {
        Map<String, CoverageBucket> buckets = new LinkedHashMap<>();
        List<Map<String, Object>> unresolvedExamples = new ArrayList<>();
        int automaticCount = 0;
        int manualCount = 0;
        int discoveryCount = 0;
        int unresolvedCount = 0;

        for (Product product : knowledgeBaseService.getKnowledgeBase().products().values()) {
            SupplierResolution resolution = supplierDirectoryService.resolveCatalogProduct(product);
            if (resolution.profile().isPresent()) {
                SupplierProfile profile = resolution.profile().get();
                CoverageBucket bucket = buckets.computeIfAbsent(profile.id(), ignored -> new CoverageBucket(profile));
                bucket.count++;
                bucket.examples.add(example(product));
                if (SupplierDirectoryService.UNPROFILED_SUPPLIER_ID.equals(profile.id())) {
                    discoveryCount++;
                } else if (profile.automaticEnabled()) {
                    automaticCount++;
                } else {
                    manualCount++;
                }
                continue;
            }

            unresolvedCount++;
            if (unresolvedExamples.size() < 10) {
                unresolvedExamples.add(example(product));
            }
        }

        int total = knowledgeBaseService.getKnowledgeBase().products().size();
        return Map.of(
                "total_products", total,
                "automatic_products", automaticCount,
                "manual_review_products", manualCount,
                "unprofiled_discovery_products", discoveryCount,
                "unresolved_products", unresolvedCount,
                "automatic_ratio", total == 0 ? 0.0 : (double) automaticCount / total,
                "profiles", buckets.values().stream().map(CoverageBucket::toMap).toList(),
                "unresolved_examples", unresolvedExamples
        );
    }

    private Map<String, Object> example(Product product) {
        return Map.of(
                "item_id", clean(product.itemId()),
                "name", clean(product.name()),
                "maker", clean(product.maker()),
                "brand", clean(product.brand())
        );
    }

    private String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static final class CoverageBucket {
        private final SupplierProfile profile;
        private int count;
        private final List<Map<String, Object>> examples = new ArrayList<>();

        private CoverageBucket(SupplierProfile profile) {
            this.profile = profile;
        }

        private Map<String, Object> toMap() {
            boolean discoveryOnly = SupplierDirectoryService.UNPROFILED_SUPPLIER_ID.equals(profile.id());
            return Map.of(
                    "supplier_id", profile.id(),
                    "supplier_name", discoveryOnly ? "미등록 공급사/제조사 탐색 대상" : profile.name(),
                    "automatic_enabled", profile.automaticEnabled(),
                    "discovery_only", discoveryOnly,
                    "product_count", count,
                    "examples", examples.stream().limit(5).toList()
            );
        }
    }
}
