package com.colab.kolabshop.controller;

import com.colab.kolabshop.dto.BuyerQuotePreviewResponse;
import com.colab.kolabshop.dto.BuyerQuoteRequest;
import com.colab.kolabshop.dto.InquiryCaseResponse;
import com.colab.kolabshop.service.BuyerQuoteRequestService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class BuyerQuoteController {
    private final BuyerQuoteRequestService buyerQuoteRequestService;

    public BuyerQuoteController(BuyerQuoteRequestService buyerQuoteRequestService) {
        this.buyerQuoteRequestService = buyerQuoteRequestService;
    }

    @PostMapping("/api/buyer/quote-requests/preview")
    public BuyerQuotePreviewResponse preview(@Valid @RequestBody BuyerQuoteRequest request) {
        return buyerQuoteRequestService.preview(request);
    }

    @PostMapping("/api/buyer/quote-requests")
    public InquiryCaseResponse submit(@Valid @RequestBody BuyerQuoteRequest request) {
        return buyerQuoteRequestService.submit(request);
    }
}
