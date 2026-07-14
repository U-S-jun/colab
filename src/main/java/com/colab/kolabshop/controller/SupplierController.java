package com.colab.kolabshop.controller;

import com.colab.kolabshop.service.SupplierCoverageService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class SupplierController {
    private final SupplierCoverageService supplierCoverageService;

    public SupplierController(SupplierCoverageService supplierCoverageService) {
        this.supplierCoverageService = supplierCoverageService;
    }

    @GetMapping("/api/suppliers/coverage")
    public Map<String, Object> coverage() {
        return supplierCoverageService.sampleCoverage();
    }
}
