package com.colab.kolabshop.service;

import com.colab.kolabshop.dto.AnalyzeInquiryRequest;
import com.colab.kolabshop.dto.BuyerQuotePreviewResponse;
import com.colab.kolabshop.dto.BuyerQuoteRequest;
import com.colab.kolabshop.dto.InquiryAnalysisResponse;
import com.colab.kolabshop.dto.InquiryCaseResponse;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

@Service
public class BuyerQuoteRequestService {
    private final InquiryAnalysisService analysisService;
    private final InquiryCaseService caseService;

    public BuyerQuoteRequestService(InquiryAnalysisService analysisService, InquiryCaseService caseService) {
        this.analysisService = analysisService;
        this.caseService = caseService;
    }

    public BuyerQuotePreviewResponse preview(BuyerQuoteRequest request) {
        String composedMessage = composedMessage(request);
        InquiryAnalysisResponse analysis = analysisService.analyze(
                new AnalyzeInquiryRequest(composedMessage, request.effectiveLimit())
        );
        List<String> requestedOutputs = requestedOutputs(request, analysis);
        List<String> missingInfo = missingInfo(request, analysis);
        return new BuyerQuotePreviewResponse(
                composedMessage,
                requestedOutputs,
                missingInfo,
                buyerQuestions(missingInfo),
                operatorHandoff(request, analysis, requestedOutputs),
                readyToSubmit(analysis, request),
                analysis
        );
    }

    public InquiryCaseResponse submit(BuyerQuoteRequest request) {
        BuyerQuotePreviewResponse preview = preview(request);
        String note = "구매자 견적/구매 요청서 접수: " + String.join(", ", preview.requestedOutputs());
        return caseService.create(new AnalyzeInquiryRequest(preview.composedMessage(), request.effectiveLimit()), note);
    }

    private String composedMessage(BuyerQuoteRequest request) {
        List<String> sections = new ArrayList<>();
        sections.add(request.message().trim());

        List<String> outputs = requestedOutputs(request, null);
        if (!outputs.isEmpty()) {
            sections.add("요청 조건: " + String.join(", ", outputs));
        }

        List<String> contact = new ArrayList<>();
        addContact(contact, "이름", request.customerName());
        addContact(contact, "소속", request.organization());
        addContact(contact, "이메일", request.email());
        addContact(contact, "전화", request.phone());
        if (!contact.isEmpty()) {
            sections.add("고객 정보: " + String.join(" / ", contact));
        }

        return String.join("\n\n", sections);
    }

    private List<String> requestedOutputs(BuyerQuoteRequest request, InquiryAnalysisResponse analysis) {
        LinkedHashSet<String> outputs = new LinkedHashSet<>();
        if (isTrue(request.quoteRequired())) {
            outputs.add("견적서");
        }
        if (isTrue(request.stockCheckRequired())) {
            outputs.add("재고 확인");
        }
        if (isTrue(request.deliveryCheckRequired())) {
            outputs.add("납기 확인");
        }
        if (isTrue(request.taxInvoiceRequired())) {
            outputs.add("세금계산서");
        }
        if (isTrue(request.purchaseAgentRequired())) {
            outputs.add("구매대행 가능 여부");
        }
        if (isTrue(request.sampleMoqRequired())) {
            outputs.add("샘플/MOQ 확인");
        }
        if (analysis != null) {
            outputs.addAll(analysis.structuredInquiry().requestedOutputs());
            if (analysis.structuredInquiry().intents().contains("purchase_agent")) {
                outputs.add("구매대행 가능 여부");
            }
        }
        if (outputs.isEmpty()) {
            outputs.add("상품 확인");
        }
        return List.copyOf(outputs);
    }

    private List<String> missingInfo(BuyerQuoteRequest request, InquiryAnalysisResponse analysis) {
        LinkedHashSet<String> missing = new LinkedHashSet<>(analysis.missingInfo());
        if (!hasContact(request)) {
            missing.add("연락 가능한 이메일 또는 전화번호");
        }
        if (isTrue(request.taxInvoiceRequired()) && isBlank(request.organization())) {
            missing.add("세금계산서 발행 사업자 정보");
        }
        if (isTrue(request.sampleMoqRequired()) && analysis.structuredInquiry().quantities().isEmpty()) {
            missing.add("희망 샘플 수량 또는 목표 구매 수량");
        }
        return List.copyOf(missing);
    }

    private List<String> buyerQuestions(List<String> missingInfo) {
        List<String> questions = new ArrayList<>();
        for (String missing : missingInfo) {
            questions.add(switch (missing) {
                case "연락 가능한 이메일 또는 전화번호" -> "견적 회신을 받을 이메일 또는 전화번호를 입력해 주세요.";
                case "세금계산서 발행 사업자 정보" -> "세금계산서가 필요하면 사업자명 또는 사업자 정보를 함께 남겨 주세요.";
                case "희망 샘플 수량 또는 목표 구매 수량" -> "샘플/MOQ 확인을 위해 희망 샘플 수량 또는 예상 구매 수량을 알려 주세요.";
                default -> missing + " 정보를 보완하면 운영자가 더 빠르게 확인할 수 있습니다.";
            });
        }
        return List.copyOf(questions);
    }

    private List<String> operatorHandoff(
            BuyerQuoteRequest request,
            InquiryAnalysisResponse analysis,
            List<String> requestedOutputs
    ) {
        List<String> handoff = new ArrayList<>();
        handoff.add("구매자가 견적/구매 요청 작성 화면에서 제출한 요청입니다.");
        handoff.add("요청 조건: " + String.join(", ", requestedOutputs));
        if (hasContact(request)) {
            handoff.add("회신 연락처: " + contactSummary(request));
        }
        if (!analysis.lineItems().isEmpty()) {
            handoff.add("복수 품목 " + analysis.lineItems().size() + "개가 감지되었습니다.");
        }
        if (!analysis.productHits().isEmpty()) {
            handoff.add("상위 후보: " + analysis.productHits().getFirst().name());
        }
        return List.copyOf(handoff);
    }

    private boolean readyToSubmit(InquiryAnalysisResponse analysis, BuyerQuoteRequest request) {
        boolean hasProductReference = !analysis.structuredInquiry().productCodes().isEmpty()
                || !analysis.structuredInquiry().productMentions().isEmpty()
                || !analysis.structuredInquiry().urls().isEmpty()
                || !analysis.lineItems().isEmpty();
        return hasProductReference && hasContact(request);
    }

    private boolean hasContact(BuyerQuoteRequest request) {
        return !isBlank(request.email()) || !isBlank(request.phone());
    }

    private String contactSummary(BuyerQuoteRequest request) {
        List<String> contact = new ArrayList<>();
        addContact(contact, "이름", request.customerName());
        addContact(contact, "소속", request.organization());
        addContact(contact, "이메일", request.email());
        addContact(contact, "전화", request.phone());
        return String.join(" / ", contact);
    }

    private void addContact(List<String> contact, String label, String value) {
        if (!isBlank(value)) {
            contact.add(label + " " + value.trim());
        }
    }

    private boolean isTrue(Boolean value) {
        return Boolean.TRUE.equals(value);
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
