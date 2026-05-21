const messageInput = document.querySelector("#message");
const limitInput = document.querySelector("#limit");
const form = document.querySelector("#inquiryForm");
const clearButton = document.querySelector("#clearButton");
const errorText = document.querySelector("#errorText");
const metaLine = document.querySelector("#metaLine");
const catalogStatus = document.querySelector("#catalogStatus");
const orderStatus = document.querySelector("#orderStatus");
const sampleQuestions = document.querySelector("#sampleQuestions");
const resultSummary = document.querySelector("#resultSummary");
const decisionBadges = document.querySelector("#decisionBadges");
const processingSummary = document.querySelector("#processingSummary");
const requestDetails = document.querySelector("#requestDetails");
const operatorChecklist = document.querySelector("#operatorChecklist");
const missingInfo = document.querySelector("#missingInfo");
const followUpQuestions = document.querySelector("#followUpQuestions");
const customerMessage = document.querySelector("#customerMessage");
const productHits = document.querySelector("#productHits");
const riskWarnings = document.querySelector("#riskWarnings");
const structuredInfo = document.querySelector("#structuredInfo");
const similarInquiries = document.querySelector("#similarInquiries");

const initialMessage = messageInput.value;

form.addEventListener("submit", async (event) => {
    event.preventDefault();
    await analyze();
});

clearButton.addEventListener("click", () => {
    messageInput.value = initialMessage;
    errorText.textContent = "";
});

loadMeta();

async function loadMeta() {
    try {
        const response = await fetch("/api/meta");
        if (!response.ok) {
            throw new Error("meta request failed");
        }
        const meta = await response.json();
        metaLine.textContent = `상품 ${formatNumber(meta.product_count)}개 · 옵션 ${formatNumber(meta.option_count)}개 · 문의 사례 ${formatNumber(meta.inquiry_example_count)}개`;
        catalogStatus.className = "badge good";
        catalogStatus.textContent = "Catalog loaded";
        orderStatus.textContent = `${formatNumber(meta.order_count)} orders`;
        renderSamples(meta.sample_questions || []);
    } catch (error) {
        metaLine.textContent = "메타 데이터 로딩 실패";
        catalogStatus.className = "badge danger";
        catalogStatus.textContent = "API error";
    }
}

async function analyze() {
    const message = messageInput.value.trim();
    if (!message) {
        errorText.textContent = "문의 원문을 입력하세요.";
        return;
    }

    setBusy(true);
    errorText.textContent = "";
    let result;
    try {
        const response = await fetch("/api/analyze", {
            method: "POST",
            headers: {"Content-Type": "application/json"},
            body: JSON.stringify({
                message,
                limit: Number(limitInput.value)
            })
        });
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        result = await response.json();
    } catch (error) {
        console.error("Analyze request failed", error);
        errorText.textContent = "분석 요청을 처리하지 못했습니다.";
        setBusy(false);
        return;
    }

    try {
        renderResult(result);
    } catch (error) {
        console.error("Result rendering failed", error, result);
        errorText.textContent = "분석 결과를 화면에 표시하지 못했습니다. 브라우저 콘솔의 Result rendering failed 로그를 확인하세요.";
    } finally {
        setBusy(false);
    }
}

function renderSamples(samples) {
    const values = safeArray(samples);
    if (!values.length) {
        sampleQuestions.innerHTML = empty("샘플 문의 없음");
        return;
    }
    sampleQuestions.innerHTML = values.slice(0, 6).map((sample) => (
        `<button type="button" data-sample="${escapeAttr(sample)}">${escapeHtml(trim(sample, 140))}</button>`
    )).join("");

    sampleQuestions.querySelectorAll("button").forEach((button) => {
        button.addEventListener("click", () => {
            messageInput.value = button.dataset.sample;
            messageInput.focus();
        });
    });
}

function renderResult(result) {
    const decision = result.match_decision || {};
    const structured = result.structured_inquiry || {};
    const hits = safeArray(result.product_hits);
    const brief = result.operator_brief || {};
    const warnings = safeArray(result.assist_warnings);
    const riskItems = uniqueValues([
        ...warnings,
        ...safeArray(brief.risk_flags),
        ...safeArray(result.blocked_auto_answers).map((item) => `자동 확정 금지: ${item}`)
    ]);

    setText(resultSummary, overviewText(decision, structured, hits, result.requires_operator_review));
    setHtml(decisionBadges, [
        badge(statusTone(decision.status), statusText(decision.status)),
        badge(result.requires_operator_review ? "warn" : "good", result.requires_operator_review ? "운영자 확인" : "자동 분류 가능"),
        ...primaryIntentBadges(structured.intents),
        badge(String(result.assist_mode || "").startsWith("llm_") ? "info" : "neutral", modeText(result.assist_mode))
    ].join(""));

    setHtml(processingSummary, renderProcessingSummary(brief, decision, hits, result.requires_operator_review));
    setHtml(productHits, renderHits(hits));
    setHtml(requestDetails, renderRequestDetails(structured));
    setHtml(operatorChecklist, renderChecklist(brief.next_actions));

    setHtml(missingInfo, renderList("누락 정보", result.missing_info));
    setHtml(followUpQuestions, renderList("고객 확인 질문", result.follow_up_questions));
    setText(customerMessage, result.customer_message || "");
    setHtml(riskWarnings, renderRiskWarnings(riskItems));
    setHtml(structuredInfo, renderStructured(structured));
    setHtml(similarInquiries, renderSimilar(result.similar_inquiries));
}

function overviewText(decision, structured, hits, requiresReview) {
    const topIntent = safeArray(structured.intents).map(intentText).find(Boolean) || "의도 미확인";
    const product = decision.selected_name || hits[0]?.name || "상품 후보 없음";
    const review = requiresReview ? "운영자 확인 필요" : "자동 분류 가능";
    return `${topIntent} · ${trim(product, 48)} · ${review}`;
}

function renderProcessingSummary(brief, decision, hits, requiresReview) {
    const selectedName = decision.selected_name || hits[0]?.name || "후보 없음";
    const selectedItemId = decision.selected_item_id || hits[0]?.item_id || "";
    const confidence = Math.round((decision.confidence || 0) * 100);
    return [
        `<div class="summary-line">${escapeHtml(brief.summary || "처리 요약 없음")}</div>`,
        `<div class="summary-grid">
            ${summaryMetric("처리 상태", statusText(decision.status))}
            ${summaryMetric("선택 후보", selectedItemId ? `${selectedName} (${selectedItemId})` : selectedName)}
            ${summaryMetric("신뢰도", `${confidence}%`)}
            ${summaryMetric("검토", requiresReview ? "필요" : "낮음")}
        </div>`
    ].join("");
}

function summaryMetric(label, value) {
    return `<div class="summary-metric">
        <span>${escapeHtml(label)}</span>
        <strong>${escapeHtml(value || "-")}</strong>
    </div>`;
}

function renderRequestDetails(structured) {
    const rows = [
        ["문의 유형", tags(safeArray(structured.intents).map(intentText))],
        ["요청 산출물", tags(structured.requested_outputs)],
        ["상품 코드", tags(structured.product_codes)],
        ["제품 표현", tags(safeArray(structured.product_mentions).map((item) => item?.text))],
        ["수량/단위", tags(safeArray(structured.quantities).map((item) => item?.text))],
        ["스펙/조건", tags(safeArray(structured.specs).map((item) => item?.text))],
        ["URL", urlTags(structured.urls)]
    ];
    return rows.map(([key, value]) => (
        `<div class="request-row">
            <span class="kv-key">${escapeHtml(key)}</span>
            <div>${value || empty("없음")}</div>
        </div>`
    )).join("");
}

function renderChecklist(items) {
    const values = safeArray(items);
    if (!values.length) {
        return empty("운영자 체크리스트 없음");
    }
    return `<ol class="checklist">${values.map((item) => `<li>${escapeHtml(item)}</li>`).join("")}</ol>`;
}

function renderRiskWarnings(items) {
    const values = safeArray(items);
    if (!values.length) {
        return empty("주의사항 없음");
    }
    return `<ul class="list risk-list">${values.map((item) => `<li>${escapeHtml(item)}</li>`).join("")}</ul>`;
}

function renderHits(hits) {
    const values = safeArray(hits);
    if (!values.length) {
        return empty("상품 후보 없음");
    }
    return values.map((hit) => {
        const itemId = hit.item_id || hit.itemId || "";
        const pageUrl = kolabshopProductUrl(itemId);
        const options = safeArray(hit.matched_options).map((option) => (
            `<div class="option-row">
                <span>${escapeHtml(option.catno || option.model || "-")}</span>
                <span>${escapeHtml(option.description || option.model || "-")}</span>
                <span>${escapeHtml(option.unit || "-")}</span>
                <span>${option.price > 0 ? `${formatNumber(option.price)}원` : "가격 확인"}</span>
            </div>`
        )).join("");
        const reasons = safeArray(hit.matched_reasons).slice(0, 3).map((reason) => chip(reason, "neutral")).join("");
        const price = hit.price > 0 ? `${formatNumber(hit.price)}원` : "가격 확인";

        return `<article class="hit">
            <div class="hit-title">
                <strong>${escapeHtml(hit.name || "-")}</strong>
                <a class="external-link" href="${escapeAttr(pageUrl)}" target="_blank" rel="noopener noreferrer">상세 페이지</a>
            </div>
            <div class="hit-meta">
                ${chip(`ID ${itemId || "-"}`)}
                ${chip(hit.category || "미분류")}
                ${chip(hit.maker || "제조사 없음")}
                ${chip(price)}
                ${chip(`샘플 재고 ${hit.stock_qty ?? 0}`)}
                ${chip(hit.sold_out ? "품절" : "판매 가능", hit.sold_out ? "danger" : "good")}
                ${chip(`점수 ${hit.score ?? 0}`, "info")}
            </div>
            <div class="tag-wrap">${reasons}</div>
            <div class="option-grid">${options || "<span class=\"empty-state\">옵션 매칭 없음</span>"}</div>
        </article>`;
    }).join("");
}

function renderStructured(structured) {
    const rows = [
        ["의도", tags(structured.intents)],
        ["상품 코드", tags(structured.product_codes)],
        ["제품 표현", tags(safeArray(structured.product_mentions).map((item) => item?.text))],
        ["수량", tags(safeArray(structured.quantities).map((item) => item?.text))],
        ["스펙", tags(safeArray(structured.specs).map((item) => item?.text))],
        ["URL", tags(structured.urls)],
        ["요청 산출물", tags(structured.requested_outputs)],
        ["신뢰도", `<span class="badge ${confidenceTone(structured.confidence)}">${Math.round((structured.confidence || 0) * 100)}%</span>`]
    ];
    return rows.map(([key, value]) => (
        `<div class="kv-row"><span class="kv-key">${escapeHtml(key)}</span><div>${value || empty("없음")}</div></div>`
    )).join("");
}

function renderSimilar(items) {
    const values = safeArray(items);
    if (!values.length) {
        return empty("유사 문의 없음");
    }
    return values.map((item) => (
        `<article class="hit">
            <div class="hit-title">
                <strong>${escapeHtml(item.source || "source")}</strong>
                <span class="badge neutral">${escapeHtml(String(item.score ?? 0))}</span>
            </div>
            <p>${escapeHtml(item.text || "")}</p>
        </article>`
    )).join("");
}

function renderList(label, items) {
    const values = safeArray(items);
    if (!values.length) {
        return empty(`${label} 없음`);
    }
    return `<ul class="list">${values.map((item) => `<li>${escapeHtml(item)}</li>`).join("")}</ul>`;
}

function tags(items) {
    const values = safeArray(items).filter(Boolean);
    if (!values.length) {
        return "";
    }
    return `<div class="tag-wrap">${values.map((item) => chip(item)).join("")}</div>`;
}

function urlTags(items) {
    const values = safeArray(items).filter(Boolean);
    if (!values.length) {
        return "";
    }
    return `<div class="tag-wrap">${values.map((item) => (
        `<a class="chip neutral chip-link" href="${escapeAttr(item)}" target="_blank" rel="noopener noreferrer">${escapeHtml(trim(item, 72))}</a>`
    )).join("")}</div>`;
}

function chip(text, tone = "neutral") {
    return `<span class="chip ${tone}">${escapeHtml(text)}</span>`;
}

function badge(tone, text) {
    return `<span class="badge ${tone}">${escapeHtml(text)}</span>`;
}

function empty(text) {
    return `<div class="empty-state">${escapeHtml(text)}</div>`;
}

function statusText(status) {
    return {
        exact_match: "확정 후보",
        candidate: "후보 제안",
        ambiguous: "후보 확인",
        low_confidence: "낮은 신뢰도",
        no_match: "매칭 없음"
    }[status] || "대기";
}

function statusTone(status) {
    return {
        exact_match: "good",
        candidate: "info",
        ambiguous: "warn",
        low_confidence: "danger",
        no_match: "danger"
    }[status] || "neutral";
}

function confidenceTone(value) {
    if (value >= 0.8) {
        return "good";
    }
    if (value >= 0.55) {
        return "warn";
    }
    return "danger";
}

function modeText(mode) {
    return {
        llm_enhanced: "LLM enhanced",
        llm_assisted: "LLM assisted",
        llm_failed_fallback: "LLM fallback",
        heuristic_fallback: "Heuristic"
    }[mode] || "Heuristic";
}

function primaryIntentBadges(intents) {
    return safeArray(intents).slice(0, 2).map((intent) => badge("neutral", intentText(intent)));
}

function intentText(intent) {
    return {
        quote: "견적",
        stock_check: "재고 확인",
        delivery_check: "납기 확인",
        tax_invoice: "세금계산서",
        purchase_agent: "구매대행",
        order_support: "주문 지원",
        product_lookup: "상품 확인",
        general_inquiry: "일반 문의"
    }[intent] || intent;
}

function uniqueValues(items) {
    return [...new Set(safeArray(items).filter((item) => item && String(item).trim()).map((item) => String(item).trim()))];
}

function kolabshopProductUrl(itemId) {
    return `https://www.kolabshop.com/shop/item.php?it_id=${encodeURIComponent(String(itemId || ""))}`;
}

function setBusy(isBusy) {
    form.querySelectorAll("button, textarea, select").forEach((element) => {
        element.disabled = isBusy;
    });
}

function setText(element, value) {
    if (element) {
        element.textContent = value;
    }
}

function setHtml(element, value) {
    if (element) {
        element.innerHTML = value;
    }
}

function safeArray(value) {
    return Array.isArray(value) ? value : [];
}

function trim(text, limit) {
    const value = String(text ?? "");
    return value.length <= limit ? value : `${value.slice(0, limit - 1)}...`;
}

function formatNumber(value) {
    return Number(value || 0).toLocaleString("ko-KR");
}

function escapeHtml(value) {
    return String(value ?? "")
        .replaceAll("&", "&amp;")
        .replaceAll("<", "&lt;")
        .replaceAll(">", "&gt;")
        .replaceAll("\"", "&quot;")
        .replaceAll("'", "&#039;");
}

function escapeAttr(value) {
    return escapeHtml(value).replaceAll("\n", " ");
}
