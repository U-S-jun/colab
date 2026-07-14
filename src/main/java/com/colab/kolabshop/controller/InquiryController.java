package com.colab.kolabshop.controller;

import com.colab.kolabshop.dto.AnalyzeInquiryRequest;
import com.colab.kolabshop.dto.InquiryAnalysisResponse;
import com.colab.kolabshop.dto.InquiryCaseResponse;
import com.colab.kolabshop.dto.InquiryCaseSummary;
import com.colab.kolabshop.dto.UpdateInquiryCaseRequest;
import com.colab.kolabshop.service.InquiryAnalysisService;
import com.colab.kolabshop.service.InquiryCaseService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
public class InquiryController {
    private final InquiryAnalysisService inquiryAnalysisService;
    private final InquiryCaseService inquiryCaseService;

    public InquiryController(InquiryAnalysisService inquiryAnalysisService, InquiryCaseService inquiryCaseService) {
        this.inquiryAnalysisService = inquiryAnalysisService;
        this.inquiryCaseService = inquiryCaseService;
    }

    @PostMapping({"/api/analyze", "/api/inquiries/analyze"})
    public InquiryAnalysisResponse analyze(@Valid @RequestBody AnalyzeInquiryRequest request) {
        return inquiryAnalysisService.analyze(request);
    }

    @PostMapping("/api/inquiries")
    public InquiryCaseResponse createCase(@Valid @RequestBody AnalyzeInquiryRequest request) {
        return inquiryCaseService.create(request);
    }

    @GetMapping("/api/inquiries")
    public List<InquiryCaseSummary> listCases() {
        return inquiryCaseService.list();
    }

    @GetMapping("/api/inquiries/{id}")
    public InquiryCaseResponse getCase(@PathVariable long id) {
        return inquiryCaseService.find(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Inquiry case not found."));
    }

    @PatchMapping("/api/inquiries/{id}")
    public InquiryCaseResponse updateCase(
            @PathVariable long id,
            @Valid @RequestBody UpdateInquiryCaseRequest request
    ) {
        try {
            return inquiryCaseService.update(id, request)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Inquiry case not found."));
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage(), exception);
        }
    }

    @GetMapping("/api/inquiries/statuses")
    public Map<String, String> statuses() {
        return inquiryCaseService.statusLabels();
    }
}
