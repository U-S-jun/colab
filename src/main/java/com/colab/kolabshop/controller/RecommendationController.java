package com.colab.kolabshop.controller;

import com.colab.kolabshop.dto.RecommendationEventRequest;
import com.colab.kolabshop.dto.RecommendationEventResponse;
import com.colab.kolabshop.dto.RecommendationPreviewRequest;
import com.colab.kolabshop.dto.RecommendationPreviewResponse;
import com.colab.kolabshop.service.RecommendationEventService;
import com.colab.kolabshop.service.RecommendationService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class RecommendationController {
    private final RecommendationService recommendationService;
    private final RecommendationEventService recommendationEventService;

    public RecommendationController(
            RecommendationService recommendationService,
            RecommendationEventService recommendationEventService
    ) {
        this.recommendationService = recommendationService;
        this.recommendationEventService = recommendationEventService;
    }

    @PostMapping("/api/recommendations/preview")
    public RecommendationPreviewResponse preview(@Valid @RequestBody RecommendationPreviewRequest request) {
        return recommendationService.preview(request);
    }

    @PostMapping("/api/recommendations/{recommendationId}/events")
    public RecommendationEventResponse recordEvent(
            @PathVariable String recommendationId,
            @Valid @RequestBody RecommendationEventRequest request
    ) {
        return recommendationEventService.recordCustomerEvent(recommendationId, request);
    }

    @PatchMapping("/api/recommendations/{recommendationId}/operator-feedback")
    public RecommendationEventResponse recordOperatorFeedback(
            @PathVariable String recommendationId,
            @Valid @RequestBody RecommendationEventRequest request
    ) {
        return recommendationEventService.recordOperatorFeedback(recommendationId, request);
    }

    @GetMapping("/api/recommendations/{recommendationId}/events")
    public List<RecommendationEventResponse> events(@PathVariable String recommendationId) {
        return recommendationEventService.events(recommendationId);
    }
}
