package com.colab.kolabshop.controller;

import com.colab.kolabshop.dto.AnalyzeInquiryRequest;
import com.colab.kolabshop.dto.InquiryAnalysisResponse;
import com.colab.kolabshop.service.InquiryAnalysisService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class InquiryController {
    private final InquiryAnalysisService inquiryAnalysisService;

    public InquiryController(InquiryAnalysisService inquiryAnalysisService) {
        this.inquiryAnalysisService = inquiryAnalysisService;
    }

    @PostMapping({"/api/analyze", "/api/inquiries/analyze"})
    public InquiryAnalysisResponse analyze(@Valid @RequestBody AnalyzeInquiryRequest request) {
        return inquiryAnalysisService.analyze(request);
    }
}
