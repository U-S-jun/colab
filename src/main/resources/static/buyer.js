const buyerQuoteForm = document.querySelector("#buyerQuoteForm");
const quoteMessage = document.querySelector("#quoteMessage");
const quoteLimit = document.querySelector("#quoteLimit");
const buyerError = document.querySelector("#buyerError");
const buyerMeta = document.querySelector("#buyerMeta");
const submitQuoteButton = document.querySelector("#submitQuoteButton");
const submitResult = document.querySelector("#submitResult");
const previewStatus = document.querySelector("#previewStatus");
const requestSummary = document.querySelector("#requestSummary");
const buyerQuestions = document.querySelector("#buyerQuestions");
const operatorHandoff = document.querySelector("#operatorHandoff");
const buyerProductHits = document.querySelector("#buyerProductHits");
const buyerOperatorTasks = document.querySelector("#buyerOperatorTasks");
const buyerLineItems = document.querySelector("#buyerLineItems");

let currentPreview = null;

buyerQuoteForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    await previewQuoteRequest();
});

submitQuoteButton.addEventListener("click", submitQuoteRequest);

document.querySelectorAll("[data-sample]").forEach((button) => {
    button.addEventListener("click", async () => {
        quoteMessage.value = button.dataset.sample;
        await previewQuoteRequest();
    });
});

loadBuyerMeta();
previewQuoteRequest();

async function loadBuyerMeta() {
    try {
        const response = await fetch("/api/meta");
        const meta = await response.json();
        buyerMeta.textContent = `상품 ${formatNumber(meta.product_count)}개 · 옵션 ${formatNumber(meta.option_count)}개`;
    } catch (error) {
        buyerMeta.textContent = "Catalog unavailable";
        buyerMeta.className = "badge danger";
    }
}

async function previewQuoteRequest() {
    if (!quoteMessage.value.trim()) {
        buyerError.textContent = "견적/구매 요청 내용을 입력하세요.";
        return;
    }
    buyerError.textContent = "";
    submitResult.textContent = "";
    setBusy(true);
    try {
        const response = await fetch("/api/buyer/quote-requests/preview", {
            method: "POST",
            headers: {"Content-Type": "application/json"},
            body: JSON.stringify(payload())
        });
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        currentPreview = await response.json();
        renderPreview(currentPreview);
    } catch (error) {
        console.error("Quote preview failed", error);
        buyerError.textContent = "요청서 미리보기를 생성하지 못했습니다.";
    } finally {
        setBusy(false);
    }
}

async function submitQuoteRequest() {
    if (!quoteMessage.value.trim()) {
        buyerError.textContent = "견적/구매 요청 내용을 입력하세요.";
        return;
    }
    buyerError.textContent = "";
    submitResult.textContent = "";
    setBusy(true);
    try {
        const response = await fetch("/api/buyer/quote-requests", {
            method: "POST",
            headers: {"Content-Type": "application/json"},
            body: JSON.stringify(payload())
        });
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        const created = await response.json();
        submitResult.textContent = `운영자 큐에 #${created.id} 요청으로 접수되었습니다.`;
        currentPreview = {analysis: created.analysis};
    } catch (error) {
        console.error("Quote submit failed", error);
        buyerError.textContent = "운영자 큐에 요청을 제출하지 못했습니다.";
    } finally {
        setBusy(false);
    }
}

function payload() {
    return {
        message: quoteMessage.value.trim(),
        customer_name: value("#customerName"),
        organization: value("#organization"),
        email: value("#email"),
        phone: value("#phone"),
        quote_required: checked("#quoteRequired"),
        stock_check_required: checked("#stockCheckRequired"),
        delivery_check_required: checked("#deliveryCheckRequired"),
        tax_invoice_required: checked("#taxInvoiceRequired"),
        purchase_agent_required: checked("#purchaseAgentRequired"),
        sample_moq_required: checked("#sampleMoqRequired"),
        limit: Number(quoteLimit.value)
    };
}

function renderPreview(preview) {
    const analysis = preview.analysis || {};
    const decision = analysis.match_decision || {};
    const requestedOutputs = safeArray(preview.requested_outputs);
    previewStatus.className = `badge ${preview.ready_to_submit ? "good" : "warn"}`;
    previewStatus.textContent = preview.ready_to_submit ? "제출 가능" : "보완 권장";

    requestSummary.innerHTML = [
        `<div class="summary-line">${escapeHtml(summaryText(preview, analysis, decision))}</div>`,
        `<div class="summary-grid">
            ${summaryMetric("요청 조건", requestedOutputs.join(", ") || "-")}
            ${summaryMetric("매칭 상태", statusText(decision.status))}
            ${summaryMetric("품목 수", String(lineItemCount(analysis)))}
            ${summaryMetric("운영자 확인", analysis.requires_operator_review ? "필요" : "낮음")}
        </div>`
    ].join("");
    buyerQuestions.innerHTML = renderList(preview.buyer_questions, "보완 질문 없음");
    operatorHandoff.innerHTML = renderList(preview.operator_handoff, "전달 메모 없음");
    buyerProductHits.innerHTML = renderHits(safeArray(analysis.product_hits), preview);
    buyerOperatorTasks.innerHTML = renderOperatorTasks(safeArray(analysis.operator_tasks));
    buyerLineItems.innerHTML = renderQuoteLineItems(safeArray(analysis.quote_line_items), safeArray(analysis.line_items));
}

function summaryText(preview, analysis, decision) {
    const product = decision.selected_name || safeArray(analysis.product_hits)[0]?.name || "상품 후보 확인 필요";
    const missingCount = safeArray(preview.missing_info).length;
    const missing = missingCount ? `보완 ${missingCount}개` : "필수 보완 없음";
    return `${trim(product, 64)} · ${missing}`;
}

function renderHits(hits, preview) {
    const outputs = safeArray(preview?.requested_outputs);
    const urls = safeArray(preview?.analysis?.structured_inquiry?.urls);
    if (outputs.includes("구매대행 가능 여부") && urls.length) {
        return `<div class="empty-state">외부 구매대행 요청입니다. 운영자가 외부 URL과 구매 가능 여부를 확인합니다.</div>
            <div class="tag-wrap">${urls.map((url) => (
                `<a class="chip neutral chip-link" href="${escapeAttr(url)}" target="_blank" rel="noopener noreferrer">${escapeHtml(trim(url, 72))}</a>`
            )).join("")}</div>`;
    }
    if (!hits.length) {
        return empty("상품 후보 없음. 상품명, 상품코드, Cat.No, 외부 URL을 더 구체적으로 입력해 주세요.");
    }
    return hits.slice(0, 5).map((hit) => {
        const option = safeArray(hit.matched_options)[0];
        const itemId = hit.item_id || hit.itemId || "";
        const optionText = option ? `${option.catno || option.model || "옵션"} · ${option.description || option.model || ""}` : "대표 옵션 확인 필요";
        const price = hit.price > 0 ? `${formatNumber(hit.price)}원` : "가격 확인";
        return `<a class="buyer-hit" href="${escapeAttr(kolabshopProductUrl(itemId))}" target="_blank" rel="noopener noreferrer">
            <div class="product-mark">${markText(hit.name)}</div>
            <div class="buyer-hit-main">
                <div class="hit-title">
                    <strong>${escapeHtml(hit.name || "-")}</strong>
                    <span class="badge info">점수 ${escapeHtml(String(hit.score ?? 0))}</span>
                </div>
                <div class="hit-meta">
                    ${chip(`ID ${itemId || "-"}`)}
                    ${chip(hit.category || "미분류")}
                    ${chip(hit.maker || "제조사 확인")}
                    ${chip(price)}
                    ${chip("운영자 실확인", "warn")}
                </div>
                <p class="option-preview">${escapeHtml(optionText)}</p>
            </div>
        </a>`;
    }).join("");
}

function renderLineItems(items) {
    if (!items.length) {
        return empty("복수 품목으로 분해되지 않았습니다.");
    }
    return items.map((item) => {
        const decision = item.match_decision || {};
        const hits = safeArray(item.product_hits);
        return `<article class="line-item">
            <div class="hit-title">
                <strong>${escapeHtml(item.label || "품목")}</strong>
                <span class="badge ${statusTone(decision.status)}">${escapeHtml(statusText(decision.status))}</span>
            </div>
            <p class="line-item-text">${escapeHtml(item.text || "")}</p>
            <div class="summary-grid compact-grid">
                ${summaryMetric("후보", decision.selected_name || hits[0]?.name || "후보 없음")}
                ${summaryMetric("누락", String(safeArray(item.missing_info).length))}
                ${summaryMetric("검토", item.requires_operator_review ? "필요" : "낮음")}
            </div>
        </article>`;
    }).join("");
}

function renderOperatorTasks(tasks) {
    if (!tasks.length) {
        return empty("자동 처리 태스크 없음");
    }
    return tasks.map((task) => (
        `<article class="task-card">
            <div class="hit-title">
                <strong>${escapeHtml(task.title || "태스크")}</strong>
                <span class="badge ${taskStatusTone(task.status)}">${escapeHtml(taskStatusText(task.status))}</span>
            </div>
            <p>${escapeHtml(task.detail || "-")}</p>
            <div class="tag-wrap">${chip(taskCategoryText(task.category), "neutral")}</div>
        </article>`
    )).join("");
}

function renderQuoteLineItems(items, fallbackLineItems) {
    if (!items.length) {
        return renderLineItems(fallbackLineItems);
    }
    return items.map((item) => (
        `<article class="quote-line">
            <div class="hit-title">
                <strong>${escapeHtml(item.label || "품목")}</strong>
                <span class="badge ${statusTone(item.match_status)}">${escapeHtml(statusText(item.match_status))}</span>
            </div>
            <p class="line-item-text">${escapeHtml(item.source_text || "")}</p>
            <div class="request-grid quote-line-grid">
                ${quoteLineRow("선택 후보", item.selected_name || "후보 없음")}
                ${quoteLineRow("상품 코드", safeArray(item.product_codes).join(", ") || "-")}
                ${quoteLineRow("수량", safeArray(item.quantities).join(", ") || "-")}
                ${quoteLineRow("요청 조건", safeArray(item.requested_outputs).join(", ") || "-")}
                ${quoteLineRow("누락 정보", safeArray(item.missing_info).join(", ") || "-")}
            </div>
        </article>`
    )).join("");
}

function quoteLineRow(label, value) {
    return `<div class="request-row">
        <span class="kv-key">${escapeHtml(label)}</span>
        <div>${escapeHtml(value)}</div>
    </div>`;
}

function renderList(items, emptyText) {
    const values = safeArray(items);
    if (!values.length) {
        return empty(emptyText);
    }
    return `<ul class="list">${values.map((item) => `<li>${escapeHtml(item)}</li>`).join("")}</ul>`;
}

function summaryMetric(label, value) {
    return `<div class="summary-metric">
        <span>${escapeHtml(label)}</span>
        <strong>${escapeHtml(value || "-")}</strong>
    </div>`;
}

function lineItemCount(analysis) {
    const items = safeArray(analysis.line_items);
    return items.length || (safeArray(analysis.product_hits).length ? 1 : 0);
}

function setBusy(isBusy) {
    buyerQuoteForm.querySelectorAll("button, input, textarea, select").forEach((element) => {
        element.disabled = isBusy;
    });
}

function value(selector) {
    return document.querySelector(selector)?.value.trim() || "";
}

function checked(selector) {
    return Boolean(document.querySelector(selector)?.checked);
}

function markText(name) {
    const text = (name || "?").replace(/[^A-Za-z0-9가-힣]/g, "").slice(0, 2);
    return escapeHtml(text || "?");
}

function kolabshopProductUrl(itemId) {
    return `https://www.kolabshop.com/shop/item.php?it_id=${encodeURIComponent(String(itemId || ""))}`;
}

function chip(text, tone = "neutral") {
    return `<span class="chip ${tone}">${escapeHtml(text)}</span>`;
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

function taskStatusText(status) {
    return {
        needs_customer: "고객 보완",
        operator_check: "운영자 확인",
        ready: "준비 완료"
    }[status] || "확인";
}

function taskStatusTone(status) {
    return {
        needs_customer: "warn",
        operator_check: "info",
        ready: "good"
    }[status] || "neutral";
}

function taskCategoryText(category) {
    return {
        product_match: "상품 확인",
        missing_info: "누락 정보",
        line_items: "품목표",
        stock_check: "재고",
        delivery_check: "납기",
        quote: "견적",
        tax_invoice: "세금계산서",
        purchase_agent: "구매대행",
        sample_moq: "샘플/MOQ",
        general_review: "일반 검토",
        line_item: "품목"
    }[category] || category || "태스크";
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
