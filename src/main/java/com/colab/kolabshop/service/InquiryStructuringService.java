package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.StructuredInquiry;
import com.colab.kolabshop.dto.StructuringResult;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class InquiryStructuringService {
    private final HeuristicInquiryExtractor heuristicExtractor;
    private final LlmAssistService llmAssistService;

    public InquiryStructuringService(HeuristicInquiryExtractor heuristicExtractor, LlmAssistService llmAssistService) {
        this.heuristicExtractor = heuristicExtractor;
        this.llmAssistService = llmAssistService;
    }

    public StructuringResult structure(String message) {
        StructuredInquiry heuristic = heuristicExtractor.extract(message, "heuristic");
        if (!llmAssistService.isConfigured()) {
            return new StructuringResult(
                    heuristic,
                    "heuristic_fallback",
                    List.of("LLM 설정이 없어 규칙 기반 구조화 결과를 사용했습니다.")
            );
        }

        return llmAssistService.tryStructure(message)
                .map(llm -> new StructuringResult(merge(llm, heuristic), "llm_assisted", List.<String>of()))
                .orElseGet(() -> new StructuringResult(
                        heuristic,
                        "llm_failed_fallback",
                        List.of("LLM 구조화 호출이 실패해 규칙 기반 결과로 대체했습니다.")
                ));
    }

    private StructuredInquiry merge(StructuredInquiry llm, StructuredInquiry fallback) {
        return new StructuredInquiry(
                fallback.query(),
                choose(llm.intents(), fallback.intents()),
                choose(llm.productMentions(), fallback.productMentions()),
                choose(llm.productCodes(), fallback.productCodes()),
                choose(llm.quantities(), fallback.quantities()),
                choose(llm.specs(), fallback.specs()),
                choose(llm.urls(), fallback.urls()),
                choose(llm.requestedOutputs(), fallback.requestedOutputs()),
                choose(llm.adminRequests(), fallback.adminRequests()),
                mergeUnclearParts(llm.unclearParts(), fallback.unclearParts()),
                llm.confidence() > 0 ? llm.confidence() : fallback.confidence(),
                "llm"
        );
    }

    private <T> List<T> choose(List<T> primary, List<T> fallback) {
        return primary == null || primary.isEmpty() ? fallback : primary;
    }

    private List<String> mergeUnclearParts(List<String> primary, List<String> fallback) {
        List<String> merged = new ArrayList<>();
        if (primary != null) {
            merged.addAll(primary);
        }
        if (merged.isEmpty() && fallback != null) {
            merged.addAll(fallback);
        }
        return List.copyOf(merged);
    }
}
