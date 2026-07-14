const messageInput = document.querySelector("#message");
const limitInput = document.querySelector("#limit");
const form = document.querySelector("#inquiryForm");
const clearButton = document.querySelector("#clearButton");
const saveCaseButton = document.querySelector("#saveCaseButton");
const errorText = document.querySelector("#errorText");
const metaLine = document.querySelector("#metaLine");
const catalogStatus = document.querySelector("#catalogStatus");
const orderStatus = document.querySelector("#orderStatus");
const sampleQuestions = document.querySelector("#sampleQuestions");
const refreshCasesButton = document.querySelector("#refreshCasesButton");
const caseQueue = document.querySelector("#caseQueue");
const resultSummary = document.querySelector("#resultSummary");
const decisionBadges = document.querySelector("#decisionBadges");
const processingSummary = document.querySelector("#processingSummary");
const requestDetails = document.querySelector("#requestDetails");
const operatorChecklist = document.querySelector("#operatorChecklist");
const operatorTasks = document.querySelector("#operatorTasks");
const quoteLineItems = document.querySelector("#quoteLineItems");
const caseStatusSelect = document.querySelector("#caseStatusSelect");
const operatorNote = document.querySelector("#operatorNote");
const updateCaseButton = document.querySelector("#updateCaseButton");
const caseStateText = document.querySelector("#caseStateText");
const missingInfo = document.querySelector("#missingInfo");
const followUpQuestions = document.querySelector("#followUpQuestions");
const customerMessage = document.querySelector("#customerMessage");
const productHits = document.querySelector("#productHits");
const lineItems = document.querySelector("#lineItems");
const riskWarnings = document.querySelector("#riskWarnings");
const structuredInfo = document.querySelector("#structuredInfo");
const similarInquiries = document.querySelector("#similarInquiries");
const draftCopyButton = document.querySelector("#draftCopyButton");
const detailTabs = document.querySelectorAll("[data-detail-tab]");
const detailPanels = document.querySelectorAll("[data-detail-panel]");

const initialMessage = messageInput.value;
let currentResult = null;
let currentCase = null;
let candidateConfirmed = false;
let currentAvailabilityCheck = null;
let availabilityPollTimer = null;
let lineItemStates = new Map();
let lineItemPollTimers = new Map();
let caseStatuses = {
    new: "신규",
    checking: "확인 중",
    waiting_customer: "고객 확인 요청",
    quoting: "견적 작성",
    done: "완료"
};

form.addEventListener("submit", async (event) => {
    event.preventDefault();
    await analyze();
});

saveCaseButton.addEventListener("click", async () => {
    await analyzeAndSave();
});

clearButton.addEventListener("click", () => {
    messageInput.value = initialMessage;
    errorText.textContent = "";
    currentResult = null;
    currentCase = null;
    candidateConfirmed = false;
    clearAvailabilityCheck();
    clearLineItemAutomation();
    renderCaseControls();
});

refreshCasesButton.addEventListener("click", loadCases);
updateCaseButton.addEventListener("click", updateCurrentCase);
draftCopyButton?.addEventListener("click", copyDraftMessage);
bindDetailTabs();

loadMeta();
loadStatuses();
loadCases();
renderCaseControls();

async function loadMeta() {
    try {
        const response = await fetch("/api/meta");
        if (!response.ok) {
            throw new Error("meta request failed");
        }
        const meta = await response.json();
        metaLine.textContent = `상품 ${formatNumber(meta.product_count)}개 · 옵션 ${formatNumber(meta.option_count)}개 · 문의 사례 ${formatNumber(meta.inquiry_example_count)}개`;
        catalogStatus.className = "badge good";
        catalogStatus.textContent = "카탈로그 준비";
        orderStatus.textContent = `주문 메모 ${formatNumber(meta.order_count)}건`;
        renderSamples(meta.sample_questions || []);
    } catch (error) {
        metaLine.textContent = "메타 데이터 로딩 실패";
        catalogStatus.className = "badge danger";
        catalogStatus.textContent = "API 오류";
    }
}

function bindDetailTabs() {
    detailTabs.forEach((tab) => {
        tab.addEventListener("click", () => {
            const target = tab.dataset.detailTab;
            detailTabs.forEach((item) => item.classList.toggle("active", item === tab));
            detailPanels.forEach((panel) => {
                panel.classList.toggle("active", panel.dataset.detailPanel === target);
            });
        });
    });
}

async function copyDraftMessage() {
    const text = customerMessage?.textContent?.trim() || "";
    if (!text) {
        errorText.textContent = "복사할 답변 초안이 없습니다.";
        return;
    }
    try {
        await navigator.clipboard.writeText(text);
        errorText.textContent = "";
        draftCopyButton.textContent = "복사됨";
        window.setTimeout(() => {
            draftCopyButton.textContent = "복사";
        }, 1200);
    } catch (error) {
        errorText.textContent = "브라우저에서 복사를 허용하지 않았습니다.";
    }
}

async function loadStatuses() {
    try {
        const response = await fetch("/api/inquiries/statuses");
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        caseStatuses = await response.json();
        caseStatusSelect.innerHTML = Object.entries(caseStatuses).map(([value, label]) => (
            `<option value="${escapeAttr(value)}">${escapeHtml(label)}</option>`
        )).join("");
    } catch (error) {
        console.warn("Status loading failed", error);
    }
}

async function loadCases() {
    try {
        const response = await fetch("/api/inquiries");
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        const cases = await response.json();
        renderCaseQueue(cases);
    } catch (error) {
        console.error("Case queue loading failed", error);
        setHtml(caseQueue, empty("문의 큐 로딩 실패"));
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
        currentResult = result;
        currentCase = null;
        candidateConfirmed = false;
        clearAvailabilityCheck();
        clearLineItemAutomation();
    } catch (error) {
        console.error("Analyze request failed", error);
        errorText.textContent = "분석 요청을 처리하지 못했습니다.";
        setBusy(false);
        return;
    }

    try {
        renderResult(result);
        renderCaseControls();
    } catch (error) {
        console.error("Result rendering failed", error, result);
        errorText.textContent = "분석 결과를 화면에 표시하지 못했습니다. 브라우저 콘솔의 Result rendering failed 로그를 확인하세요.";
    } finally {
        setBusy(false);
    }
}

async function analyzeAndSave() {
    const message = messageInput.value.trim();
    if (!message) {
        errorText.textContent = "문의 원문을 입력하세요.";
        return;
    }

    setBusy(true);
    errorText.textContent = "";
    try {
        const response = await fetch("/api/inquiries", {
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
        currentCase = await response.json();
        currentResult = currentCase.analysis;
        candidateConfirmed = false;
        clearAvailabilityCheck();
        clearLineItemAutomation();
        renderResult(currentResult);
        renderCaseControls();
        await loadCases();
    } catch (error) {
        console.error("Case save failed", error);
        errorText.textContent = "문의를 분석하고 저장하지 못했습니다.";
    } finally {
        setBusy(false);
    }
}

async function loadCase(id) {
    setBusy(true);
    errorText.textContent = "";
    try {
        const response = await fetch(`/api/inquiries/${encodeURIComponent(id)}`);
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        currentCase = await response.json();
        currentResult = currentCase.analysis;
        candidateConfirmed = false;
        clearAvailabilityCheck();
        clearLineItemAutomation();
        messageInput.value = currentResult.query || "";
        renderResult(currentResult);
        renderCaseControls();
        markSelectedCase(currentCase.id);
    } catch (error) {
        console.error("Case loading failed", error);
        errorText.textContent = "저장된 문의를 불러오지 못했습니다.";
    } finally {
        setBusy(false);
    }
}

async function updateCurrentCase() {
    if (!currentCase) {
        errorText.textContent = "먼저 저장된 문의를 선택하세요.";
        return;
    }
    setBusy(true);
    errorText.textContent = "";
    try {
        const response = await fetch(`/api/inquiries/${encodeURIComponent(currentCase.id)}`, {
            method: "PATCH",
            headers: {"Content-Type": "application/json"},
            body: JSON.stringify({
                status: caseStatusSelect.value,
                operator_note: operatorNote.value
            })
        });
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        currentCase = await response.json();
        currentResult = currentCase.analysis;
        renderCaseControls();
        await loadCases();
        markSelectedCase(currentCase.id);
    } catch (error) {
        console.error("Case update failed", error);
        errorText.textContent = "상태와 메모를 저장하지 못했습니다.";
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

function renderCaseQueue(cases) {
    const values = safeArray(cases);
    if (!values.length) {
        setHtml(caseQueue, empty("저장된 문의 없음"));
        return;
    }
    caseQueue.innerHTML = values.map((item) => (
        `<button type="button" class="case-item" data-case-id="${escapeAttr(item.id)}">
            <span class="case-title">#${escapeHtml(item.id)} ${escapeHtml(item.title || "문의")}</span>
            <span class="case-meta">
                ${badge(statusToneByCase(item.status), statusLabel(item.status))}
                ${item.top_intent ? badge("neutral", intentText(item.top_intent)) : ""}
                ${item.line_item_count ? badge("info", `품목 ${item.line_item_count}`) : ""}
                ${item.missing_info_count ? badge("warn", `누락 ${item.missing_info_count}`) : ""}
            </span>
        </button>`
    )).join("");
    caseQueue.querySelectorAll("[data-case-id]").forEach((button) => {
        button.addEventListener("click", () => loadCase(button.dataset.caseId));
    });
    if (currentCase) {
        markSelectedCase(currentCase.id);
    }
}

function markSelectedCase(id) {
    caseQueue.querySelectorAll("[data-case-id]").forEach((button) => {
        button.classList.toggle("selected", String(button.dataset.caseId) === String(id));
    });
}

function renderCaseControls() {
    const hasCase = Boolean(currentCase);
    caseStatusSelect.disabled = !hasCase;
    operatorNote.disabled = !hasCase;
    updateCaseButton.disabled = !hasCase;
    if (!hasCase) {
        caseStatusSelect.value = "new";
        operatorNote.value = "";
        caseStateText.textContent = currentResult
            ? "현재 분석 결과는 아직 문의 큐에 저장되지 않았습니다."
            : "저장된 문의를 선택하거나 분석 후 저장하세요.";
        return;
    }
    caseStatusSelect.value = currentCase.status || "new";
    operatorNote.value = currentCase.operator_note || "";
    caseStateText.textContent = `#${currentCase.id} · ${statusLabel(currentCase.status)} · 최근 수정 ${formatDateTime(currentCase.updated_at)}`;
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

    setHtml(processingSummary, renderProcessingSummary(result, brief, decision, hits, result.requires_operator_review));
    const confirmButton = processingSummary?.querySelector("#confirmCandidateButton");
    if (confirmButton) {
        confirmButton.addEventListener("click", confirmSelectedCandidate);
    }
    setHtml(productHits, renderHits(hits));
    setHtml(requestDetails, renderRequestDetails(structured));
    setHtml(operatorChecklist, renderChecklistSection(result, brief));
    attachAvailabilityCheckHandlers();
    setHtml(operatorTasks, renderOperatorTasks(result.operator_tasks));
    setHtml(quoteLineItems, renderQuoteLineItems(result.quote_line_items));

    setHtml(missingInfo, renderList("누락 정보", result.missing_info));
    setHtml(followUpQuestions, renderList("고객 확인 질문", result.follow_up_questions));
    setText(customerMessage, customerMessageWithLineItemStatus(result.customer_message || "", result.line_items));
    setHtml(lineItems, renderLineItems(result.line_items));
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

function renderProcessingSummary(result, brief, decision, hits, requiresReview) {
    const structured = result.structured_inquiry || {};
    const selectedName = decision.selected_name || hits[0]?.name || "후보 없음";
    const selectedItemId = decision.selected_item_id || hits[0]?.item_id || "";
    const confidence = Math.round((decision.confidence || 0) * 100);
    const selected = selectedCandidate(decision, hits);
    const confirmDisabled = !selected.hit || candidateConfirmed;
    const confirmAction = `<button class="secondary compact confirm-button" type="button" id="confirmCandidateButton" ${confirmDisabled ? "disabled" : ""}>
        ${candidateConfirmed ? "확정됨" : "확정"}
    </button>`;
    return [
        `<div class="summary-line">${escapeHtml(brief.summary || "처리 요약 없음")}</div>`,
        `<div class="summary-grid">
            ${summaryMetric("처리 상태", statusText(decision.status))}
            ${summaryMetric("선택 후보", selectedItemId ? `${selectedName} (${selectedItemId})` : selectedName)}
            ${summaryMetric("신뢰도", `${confidence}%`)}
            ${summaryMetricWithAction("검토", candidateConfirmed ? confirmationLabel(selected.hit, selected.option, structured) : (requiresReview ? "필요" : "낮음"), confirmAction)}
        </div>`
    ].join("");
}

function summaryMetric(label, value) {
    return `<div class="summary-metric">
        <span>${escapeHtml(label)}</span>
        <strong>${escapeHtml(value || "-")}</strong>
    </div>`;
}

function summaryMetricWithAction(label, value, actionHtml) {
    return `<div class="summary-metric summary-action">
        <span>${escapeHtml(label)}</span>
        <div class="summary-action-row">
            <strong>${escapeHtml(value || "-")}</strong>
            ${actionHtml || ""}
        </div>
    </div>`;
}

function confirmSelectedCandidate() {
    if (!currentResult) {
        return;
    }
    candidateConfirmed = true;
    clearAvailabilityCheck();
    renderResult(currentResult);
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

function renderChecklistSection(result, brief) {
    const items = safeArray(result.line_items);
    if (items.length > 1) {
        return renderLineItemAutomationChecklist(items);
    }
    return candidateConfirmed ? renderConfirmedChecklist(result) : renderChecklist(brief.next_actions);
}

function renderLineItemAutomationChecklist(items) {
    const values = safeArray(items);
    if (!values.length) {
        return empty("품목별 처리 항목 없음");
    }
    const summary = lineItemAutomationSummary(values);
    return `<div class="line-item-automation-list">
        <div class="line-item-status-strip">
            ${summary.map((item) => badge(item.tone, item.text)).join("")}
        </div>
        ${values.map((item, index) => renderLineItemAutomationCard(item, lineItemKey(item, index), index)).join("")}
    </div>`;
}

function renderLineItemAutomationCard(item, key, index) {
    const structured = item.structured_inquiry || {};
    const decision = item.match_decision || {};
    const hits = safeArray(item.product_hits);
    const state = getLineItemState(key);
    const selected = lineItemSelectedCandidate(item, state);
    const hit = selected.hit || {};
    const option = selected.option || {};
    const itemId = hit.item_id || hit.itemId || "";
    const quantity = requestedQuantity(structured);
    const supplierInfo = supplierDirectory(hit.maker || hit.brand || "");
    const pageUrl = itemId ? kolabshopProductUrl(itemId) : "";
    const canConfirm = Boolean(selected.hit);
    const canAttempt = state.confirmed && Boolean(itemId || hit.name || option.model || option.catno);
    const confirmedLabel = state.confirmed
            ? confirmationLabel(hit, option, structured)
            : (item.requires_operator_review ? "확정 필요" : "후보 검토");
    const lookupStatus = lineItemLookupStatusText(state);
    const details = [
        ["선택 후보", decision.selected_name || hit.name || "후보 없음"],
        ["상품 ID", itemId || "-"],
        ["옵션", [option.model, option.catno].filter(Boolean).join(" / ") || "-"],
        ["수량", quantity ? `${formatNumber(quantity)}개` : "수량 확인 필요"],
        ["공급사", supplierInfo?.name || hit.maker || hit.brand || "공급사 확인 필요"],
        ["조회 상태", lookupStatus.text]
    ];
    return `<article class="line-item-automation-card" data-line-item-key="${escapeAttr(key)}">
        <div class="hit-title">
            <strong>${escapeHtml(item.label || `품목 ${index + 1}`)}</strong>
            ${badge(statusTone(decision.status), statusText(decision.status))}
            ${badge(state.confirmed ? "good" : "warn", state.confirmed ? "후보 확정" : confirmedLabel)}
        </div>
        <p class="line-item-text">${escapeHtml(item.text || "")}</p>
        <div class="request-grid quote-line-grid">
            ${details.map(([label, value]) => quoteLineRow(label, value)).join("")}
        </div>
        <div class="line-item-actions">
            <button class="secondary compact" type="button" data-line-item-confirm="${escapeAttr(key)}" ${canConfirm && !state.confirmed ? "" : "disabled"}>
                ${state.confirmed ? "확정됨" : "품목 후보 확정"}
            </button>
            <button class="secondary compact" type="button" data-line-item-availability="${escapeAttr(key)}" ${canAttempt ? "" : "disabled"}>
                공급사 재고/납기 조회
            </button>
            ${pageUrl ? `<a class="external-link" href="${escapeAttr(pageUrl)}" target="_blank" rel="noopener noreferrer">코랩샵 상세 페이지</a>` : ""}
        </div>
        ${!state.confirmed ? `<p class="muted-line">후보를 확정하면 이 품목만 별도로 공급사 재고/납기 조회를 실행할 수 있습니다.</p>` : ""}
        ${supplierInfo ? "" : `<p class="muted-line">등록된 프론트 공급사 프로필은 없지만 백엔드에서 샘플/코랩샵 페이지 정보로 공급사 추론을 시도합니다.</p>`}
        ${renderAvailabilityCheckResult(state.availabilityCheck, key)}
    </article>`;
}

function renderConfirmedChecklist(result) {
    const structured = result.structured_inquiry || {};
    const decision = result.match_decision || {};
    const hits = safeArray(result.product_hits);
    const selected = selectedCandidate(decision, hits);
    if (!selected.hit) {
        return renderChecklist(result.operator_brief?.next_actions);
    }

    const hit = selected.hit;
    const option = selected.option || {};
    const itemId = hit.item_id || hit.itemId || "";
    const quantity = requestedQuantity(structured);
    const unitPrice = Number(option.price || hit.price || 0);
    const stockQty = Number(option.stock_qty ?? option.stockQty ?? hit.stock_qty ?? hit.stockQty ?? 0);
    const subtotal = quantity && unitPrice ? quantity * unitPrice : 0;
    const vatIncluded = subtotal ? Math.round(subtotal * 1.1) : 0;
    const stockEnough = quantity && stockQty >= quantity;
    const pageUrl = itemId ? kolabshopProductUrl(itemId) : "";
    const supplierName = hit.maker || hit.brand || "공급사/제조사 정보 없음";
    const supplierInfo = supplierDirectory(hit.maker || hit.brand || "");
    const canAttemptAvailabilityCheck = Boolean(itemId || hit.name || option.model || option.catno);
    const externalReferences = externalProductReferences(hit, option);
    const missingInfoValues = safeArray(result.missing_info);
    const needsTaxInfo = missingInfoValues.some((item) => String(item).includes("세금계산서"));

    const rows = [
        automationRow(
                "상품/옵션 확정",
                "완료",
                "good",
                [
                    `${hit.name || "상품명 없음"} (${itemId || "ID 없음"})`,
                    option.model || option.catno ? `옵션 ${[option.model, option.catno].filter(Boolean).join(" / ")}` : "옵션 정보 확인 필요",
                    option.description || ""
                ],
                pageUrl ? `<a class="external-link" href="${escapeAttr(pageUrl)}" target="_blank" rel="noopener noreferrer">코랩샵 상세 페이지</a>` : ""
        ),
        automationRow(
                "카탈로그 기준 견적 산정",
                unitPrice && quantity ? "자동 산정" : "확인 필요",
                unitPrice && quantity ? "good" : "warn",
                [
                    unitPrice ? `단가 ${formatNumber(unitPrice)}원${option.unit ? ` (${option.unit})` : ""}` : "카탈로그 단가 없음",
                    quantity ? `요청 수량 ${formatNumber(quantity)}개` : "요청 수량 확인 필요",
                    subtotal ? `공급가 참고 ${formatNumber(subtotal)}원 / VAT 10% 포함 참고 ${formatNumber(vatIncluded)}원` : "금액 자동 산정 불가"
                ],
                ""
        ),
        automationRow(
                "카탈로그 재고 기준 확인",
                quantity ? (stockEnough ? "수량 충족" : "부족 가능") : "확인 필요",
                quantity && stockEnough ? "good" : "warn",
                [
                    `카탈로그 옵션 재고 ${formatNumber(stockQty)}개`,
                    quantity ? `요청 수량 ${formatNumber(quantity)}개 기준 ${stockEnough ? "충족" : "추가 확인 필요"}` : "요청 수량이 없어 재고 충족 여부 자동 판단 불가",
                    "실시간 재고 확정값은 아니므로 관리자 또는 공급사 확인 후 고객에게 안내"
                ],
                ""
        ),
        automationRow(
                "실시간 재고 확인",
                "공급사 확인 필요",
                "warn",
                [
                    `공급사/제조사: ${supplierName}`,
                    supplierInfo?.contact ? `공급사 연락처: ${supplierInfo.contact}` : "공급사 연락처 데이터 없음",
                    supplierInfo?.contact ? "공급사 홈페이지 또는 연락처로 실시간 재고와 출고 가능일 확인" : "공급사 연락처 데이터가 없으면 코랩샵 상세 페이지와 Cat.No/모델명 기준으로 확인",
                    pageUrl ? "상세 페이지에서 판매 상태와 옵션 정보를 먼저 대조" : "상세 페이지 링크 없음"
                ],
                renderAvailabilityActions(pageUrl, supplierInfo, canAttemptAvailabilityCheck)
        ),
        automationRow(
                "공급사/제조사 웹 상세 확인",
                externalReferences.some((reference) => reference.direct) ? "상세 후보 제공" : "검색 필요",
                externalReferences.some((reference) => reference.direct) ? "info" : "warn",
                [
                    "코랩샵에서 확인한 공급사/제조사명과 옵션 모델/Cat.No 기준으로 외부 상세 후보를 제공합니다.",
                    "외부 페이지의 가격, 재고, 납기는 운영자가 최종 확인 후 고객에게 안내합니다."
                ],
                renderExternalReferences(externalReferences)
        ),
        automationRow(
                "납기 확인",
                "공급사 확인 필요",
                "warn",
                [
                    "공급사 출고 가능일, 재입고 일정, 배송 조건 확인",
                    "고객에게 확정 납기 또는 출고일은 확인 후 안내"
                ],
                ""
        ),
        automationRow(
                "세금계산서 발행 정보",
                needsTaxInfo ? "고객 보완 필요" : "확인 완료 가능",
                needsTaxInfo ? "warn" : "good",
                needsTaxInfo
                        ? ["사업자등록번호, 상호, 담당자 이메일 요청", "결제 조건과 세금계산서 발행 가능 여부 내부 기준 확인"]
                        : ["세금계산서 발행 정보 누락 없음", "발행 가능 여부는 내부 기준 확인 후 안내"],
                ""
        ),
        automationRow(
                "견적서 수신 이메일 확인",
                missingInfoValues.some((item) => String(item).includes("이메일")) ? "고객 보완 필요" : "확인 완료 가능",
                missingInfoValues.some((item) => String(item).includes("이메일")) ? "warn" : "good",
                [
                    "견적서 수신 이메일과 담당자 연락처 확인",
                    "저장된 문의가 아니면 상태/메모 저장 전 회신 기록 누락 주의"
                ],
                ""
        ),
        automationRow(
                "고객 회신 전 확정 문구 검사",
                "수동 확인",
                "warn",
                [
                    "재고 있음, 출고 가능, 납기 확정, 견적 금액 확정 같은 표현 제거",
                    "Hermes 상태가 승인됨 또는 조회 완료라도 운영자가 근거 URL과 공급사 문구를 확인한 뒤 회신"
                ],
                ""
        ),
        automationRow(
                "고객 회신",
                "초안 작성 가능",
                "info",
                [
                    "견적 금액, 재고, 납기, 세금계산서 가능 여부는 확인 완료 후 회신",
                    "현재 답변 초안에 카탈로그 기준 산정값은 참고 정보로만 반영"
                ],
                ""
        )
    ];

    return `<div class="automation-checklist">${rows.join("")}</div>`;
}

function automationRow(title, status, tone, details, actionHtml) {
    return `<article class="automation-row">
        <div class="hit-title">
            <strong>${escapeHtml(title)}</strong>
            ${badge(tone, status)}
        </div>
        <ul class="list compact-list">
            ${safeArray(details).filter(Boolean).map((item) => `<li>${escapeHtml(item)}</li>`).join("")}
        </ul>
        ${actionHtml ? `<div class="automation-actions">${actionHtml}</div>` : ""}
    </article>`;
}

function renderExternalReferences(references) {
    const values = safeArray(references);
    if (!values.length) {
        return "";
    }
    return `<div class="external-reference-list">
        ${values.map((reference) => (
            `<a class="external-reference" href="${escapeAttr(reference.url)}" target="_blank" rel="noopener noreferrer">
                <strong>${escapeHtml(reference.label)}</strong>
                <span>${escapeHtml(reference.note || reference.url)}</span>
            </a>`
        )).join("")}
    </div>`;
}

function renderAvailabilityActions(pageUrl, supplierInfo, canAttempt) {
    const check = currentAvailabilityCheck;
    const supported = Boolean(supplierInfo);
    const canStart = Boolean(canAttempt);
    const controls = [
        pageUrl ? `<a class="external-link" href="${escapeAttr(pageUrl)}" target="_blank" rel="noopener noreferrer">상세 페이지 열기</a>` : "",
        `<button class="secondary compact" type="button" id="availabilityCheckButton" ${canStart ? "" : "disabled"}>
            공급사 재고/납기 조회
        </button>`
    ].filter(Boolean).join("");
    return `<div class="availability-panel">
        <div class="availability-actions">${controls}</div>
        ${supported ? "" : `<p class="muted-line">등록된 프론트 공급사 프로필은 없지만 상품 ID와 샘플/코랩샵 페이지 정보로 백엔드에서 공급사 추론을 시도합니다.</p>`}
        ${renderAvailabilityCheckResult(check)}
    </div>`;
}

function renderAvailabilityCheckResult(check, approvalTarget = "") {
    if (!check) {
        return "";
    }
    const warnings = safeArray(check.warnings);
    const status = check.status || "";
    const reviewOnly = ["queued", "running", "needs_review", "failed"].includes(status);
    const valueLabel = reviewOnly ? "후보 문구" : "확정 문구";
    const emptyValue = reviewOnly ? "운영자 확인 전" : "-";
    const details = [
        ["상태", availabilityStatusText(check.status)],
        ["검색어", check.search_keyword || check.searchKeyword || "-"],
        ["상품 일치", check.matched ? (reviewOnly ? "일치 후보" : "예") : "확인 필요"],
        [`재고 ${valueLabel}`, check.stock_text || check.stockText || emptyValue],
        [`납기 ${valueLabel}`, check.lead_time_text || check.leadTimeText || emptyValue],
        [`가격 ${valueLabel}`, check.price_text || check.priceText || emptyValue],
        ["확인 시각", formatDateTime(check.checked_at || check.checkedAt)],
        ["신뢰도", `${Math.round(Number(check.confidence || 0) * 100)}%`]
    ];
    const evidenceUrl = check.evidence_url || check.evidenceUrl || "";
    const canApprove = check.status === "succeeded";
    const approveAttrs = approvalTarget
            ? `data-line-item-approval="${escapeAttr(approvalTarget)}"`
            : `id="approveAvailabilityCheckButton"`;
    const reviewNotice = reviewOnly
            ? `<p class="review-notice">Hermes 결과는 운영자 검토 전 후보 정보입니다. 근거 URL과 공급사 페이지 문구를 확인하기 전 고객에게 재고, 납기, 가격을 확정 안내하지 마세요.</p>`
            : "";
    return `<article class="availability-result ${escapeAttr(status)}">
        <div class="hit-title">
            <strong>Hermes 공급사 조회 결과</strong>
            ${badge(availabilityStatusTone(check.status), availabilityStatusText(check.status))}
        </div>
        ${reviewNotice}
        <div class="request-grid quote-line-grid">
            ${details.map(([label, value]) => quoteLineRow(label, value)).join("")}
        </div>
        ${evidenceUrl ? `<a class="external-link" href="${escapeAttr(evidenceUrl)}" target="_blank" rel="noopener noreferrer">근거 페이지 열기</a>` : ""}
        ${warnings.length ? `<ul class="list compact-list">${warnings.map((item) => `<li>${escapeHtml(item)}</li>`).join("")}</ul>` : ""}
        ${canApprove ? `<button class="secondary compact" type="button" ${approveAttrs}>조회 결과 승인</button>` : ""}
    </article>`;
}

function attachAvailabilityCheckHandlers() {
    const checkButton = operatorChecklist?.querySelector("#availabilityCheckButton");
    if (checkButton) {
        checkButton.addEventListener("click", startAvailabilityCheck);
    }
    const approveButton = operatorChecklist?.querySelector("#approveAvailabilityCheckButton");
    if (approveButton) {
        approveButton.addEventListener("click", approveAvailabilityCheck);
    }
    operatorChecklist?.querySelectorAll("[data-line-item-confirm]").forEach((button) => {
        button.addEventListener("click", () => confirmLineItemCandidate(button.dataset.lineItemConfirm));
    });
    operatorChecklist?.querySelectorAll("[data-line-item-availability]").forEach((button) => {
        button.addEventListener("click", () => startLineItemAvailabilityCheck(button.dataset.lineItemAvailability));
    });
    operatorChecklist?.querySelectorAll("[data-line-item-approval]").forEach((button) => {
        button.addEventListener("click", () => approveLineItemAvailabilityCheck(button.dataset.lineItemApproval));
    });
}

async function startAvailabilityCheck() {
    if (!currentResult) {
        return;
    }
    const structured = currentResult.structured_inquiry || {};
    const decision = currentResult.match_decision || {};
    const selected = selectedCandidate(decision, currentResult.product_hits);
    if (!selected.hit) {
        errorText.textContent = "먼저 상품 후보를 확정하세요.";
        return;
    }
    const hit = selected.hit;
    const option = selected.option || {};
    const supplierInfo = supplierDirectory(hit.maker || hit.brand || "");
    currentAvailabilityCheck = {
        status: "running",
        supplier_name: supplierInfo?.name || hit.maker || hit.brand || "",
        item_id: hit.item_id || hit.itemId || "",
        product_name: hit.name || "",
        model: option.model || "",
        cat_no: option.catno || "",
        quantity: requestedQuantity(structured),
        search_keyword: option.model || option.catno || hit.item_id || "",
        warnings: ["Hermes 조회 요청을 전송 중입니다. 완료 전 고객 답변에 확정 반영하지 마세요."]
    };
    renderResult(currentResult);

    try {
        const response = await fetch("/api/availability-checks", {
            method: "POST",
            headers: {"Content-Type": "application/json"},
            body: JSON.stringify({
                inquiry_id: currentCase?.id || null,
                item_id: hit.item_id || hit.itemId || "",
                product_name: hit.name || "",
                model: option.model || "",
                cat_no: option.catno || "",
                quantity: requestedQuantity(structured),
                supplier_id: supplierInfo?.id || "",
                supplier_name: supplierInfo?.name || hit.maker || hit.brand || ""
            })
        });
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        currentAvailabilityCheck = await response.json();
        renderResult(currentResult);
        scheduleAvailabilityPoll(currentAvailabilityCheck);
    } catch (error) {
        console.error("Availability check failed", error);
        currentAvailabilityCheck = {
            ...currentAvailabilityCheck,
            status: "failed",
            warnings: ["공급사 재고/납기 조회 요청을 처리하지 못했습니다."]
        };
        renderResult(currentResult);
    }
}

function scheduleAvailabilityPoll(check) {
    clearAvailabilityPoll();
    if (!check || !["queued", "running"].includes(check.status)) {
        return;
    }
    availabilityPollTimer = window.setTimeout(async () => {
        try {
            const response = await fetch(`/api/availability-checks/${encodeURIComponent(check.id)}`);
            if (!response.ok) {
                throw new Error(`HTTP ${response.status}`);
            }
            currentAvailabilityCheck = await response.json();
            renderResult(currentResult);
            scheduleAvailabilityPoll(currentAvailabilityCheck);
        } catch (error) {
            console.error("Availability polling failed", error);
        }
    }, 2500);
}

async function approveAvailabilityCheck() {
    if (!currentAvailabilityCheck?.id) {
        return;
    }
    try {
        const response = await fetch(`/api/availability-checks/${encodeURIComponent(currentAvailabilityCheck.id)}/approve`, {
            method: "PATCH"
        });
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        currentAvailabilityCheck = await response.json();
        renderResult(currentResult);
    } catch (error) {
        console.error("Availability approval failed", error);
        errorText.textContent = "공급사 조회 결과를 승인하지 못했습니다.";
    }
}

function confirmLineItemCandidate(key) {
    const item = lineItemByKey(key);
    if (!item) {
        return;
    }
    const state = getLineItemState(key);
    const selected = selectedCandidate(item.match_decision || {}, item.product_hits, item.structured_inquiry || {});
    if (!selected.hit) {
        errorText.textContent = "확정할 품목 후보가 없습니다.";
        return;
    }
    clearLineItemAvailabilityPoll(key);
    state.confirmed = true;
    state.selectedHit = selected.hit;
    state.selectedOption = selected.option;
    state.availabilityCheck = null;
    errorText.textContent = "";
    renderResult(currentResult);
}

async function startLineItemAvailabilityCheck(key) {
    const item = lineItemByKey(key);
    if (!item) {
        return;
    }
    const state = getLineItemState(key);
    if (!state.confirmed) {
        errorText.textContent = "먼저 품목 후보를 확정하세요.";
        return;
    }
    const structured = item.structured_inquiry || {};
    const selected = lineItemSelectedCandidate(item, state);
    if (!selected.hit) {
        errorText.textContent = "조회할 품목 후보가 없습니다.";
        return;
    }
    const hit = selected.hit;
    const option = selected.option || {};
    const supplierInfo = supplierDirectory(hit.maker || hit.brand || "");
    state.availabilityCheck = {
        status: "running",
        supplier_name: supplierInfo?.name || hit.maker || hit.brand || "",
        item_id: hit.item_id || hit.itemId || "",
        product_name: hit.name || "",
        model: option.model || "",
        cat_no: option.catno || "",
        quantity: requestedQuantity(structured),
        search_keyword: option.model || option.catno || hit.item_id || "",
        warnings: ["이 품목의 Hermes 조회 요청을 전송 중입니다. 완료 전 고객 답변에 확정 반영하지 마세요."]
    };
    errorText.textContent = "";
    renderResult(currentResult);

    try {
        const response = await fetch("/api/availability-checks", {
            method: "POST",
            headers: {"Content-Type": "application/json"},
            body: JSON.stringify({
                inquiry_id: currentCase?.id || null,
                item_id: hit.item_id || hit.itemId || "",
                product_name: hit.name || "",
                model: option.model || "",
                cat_no: option.catno || "",
                quantity: requestedQuantity(structured),
                supplier_id: supplierInfo?.id || "",
                supplier_name: supplierInfo?.name || hit.maker || hit.brand || ""
            })
        });
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        state.availabilityCheck = await response.json();
        renderResult(currentResult);
        scheduleLineItemAvailabilityPoll(key, state.availabilityCheck);
    } catch (error) {
        console.error("Line-item availability check failed", error);
        state.availabilityCheck = {
            ...state.availabilityCheck,
            status: "failed",
            warnings: ["이 품목의 공급사 재고/납기 조회 요청을 처리하지 못했습니다."]
        };
        renderResult(currentResult);
    }
}

function scheduleLineItemAvailabilityPoll(key, check) {
    clearLineItemAvailabilityPoll(key);
    if (!check || !["queued", "running"].includes(check.status)) {
        return;
    }
    const timer = window.setTimeout(async () => {
        const state = getLineItemState(key);
        try {
            const response = await fetch(`/api/availability-checks/${encodeURIComponent(check.id)}`);
            if (!response.ok) {
                throw new Error(`HTTP ${response.status}`);
            }
            state.availabilityCheck = await response.json();
            renderResult(currentResult);
            scheduleLineItemAvailabilityPoll(key, state.availabilityCheck);
        } catch (error) {
            console.error("Line-item availability polling failed", error);
        }
    }, 2500);
    lineItemPollTimers.set(String(key), timer);
}

async function approveLineItemAvailabilityCheck(key) {
    const state = getLineItemState(key);
    if (!state.availabilityCheck?.id) {
        return;
    }
    try {
        const response = await fetch(`/api/availability-checks/${encodeURIComponent(state.availabilityCheck.id)}/approve`, {
            method: "PATCH"
        });
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        state.availabilityCheck = await response.json();
        renderResult(currentResult);
    } catch (error) {
        console.error("Line-item availability approval failed", error);
        errorText.textContent = "품목별 공급사 조회 결과를 승인하지 못했습니다.";
    }
}

function clearAvailabilityCheck() {
    clearAvailabilityPoll();
    currentAvailabilityCheck = null;
}

function clearAvailabilityPoll() {
    if (availabilityPollTimer) {
        window.clearTimeout(availabilityPollTimer);
        availabilityPollTimer = null;
    }
}

function clearLineItemAutomation() {
    clearLineItemAvailabilityPolls();
    lineItemStates = new Map();
}

function clearLineItemAvailabilityPolls() {
    lineItemPollTimers.forEach((timer) => window.clearTimeout(timer));
    lineItemPollTimers = new Map();
}

function clearLineItemAvailabilityPoll(key) {
    const normalizedKey = String(key);
    const timer = lineItemPollTimers.get(normalizedKey);
    if (timer) {
        window.clearTimeout(timer);
        lineItemPollTimers.delete(normalizedKey);
    }
}

function externalProductReferences(hit, option) {
    const maker = hit?.maker || hit?.brand || "";
    const supplierInfo = supplierDirectory(maker);
    const lookupText = productLookupText(hit, option);
    const normalizedLookup = lookupText.toLowerCase();
    const references = [];

    if (supplierInfo) {
        references.push({
            label: `${supplierInfo.name} 홈페이지`,
            note: "코랩샵 공급사/제조사 기준",
            url: supplierInfo.homepage,
            direct: false
        });
        references.push({
            label: `${supplierInfo.name} 사이트 내 검색`,
            note: lookupText,
            url: webSearchUrl(`site:${supplierInfo.domain} ${lookupText}`),
            direct: false
        });
    }

    if (supplierInfo?.id === "navimro" && option?.catno) {
        references.push({
            label: "NaviMRO 상품 상세",
            note: option.catno,
            url: `https://www.navimro.com/p/${encodeURIComponent(option.catno)}/`,
            direct: true
        });
    }

    if (normalizedLookup.includes("tygon") || normalizedLookup.includes("aaq04091") || normalizedLookup.includes("s-54-hl")) {
        references.push({
            label: "Saint-Gobain Tygon 제품군",
            note: "제조사 제품군 페이지",
            url: "https://www.fluidtransfer.saint-gobain.com/products/tygon-tubing-accessories",
            direct: true
        });
        references.push({
            label: "RHFS AAQ04091 상세",
            note: "AAQ04091 공급사 상세 후보",
            url: "https://www.rhfs.com/tubing-hose/0040.010",
            direct: true
        });
        references.push({
            label: "SunSource AAQ04091 상세",
            note: "AAQ04091 공급사 상세 후보",
            url: "https://www.sun-source.com/Product/AAQ04091-Saint-Gobain-Performance-Plastics",
            direct: true
        });
    }

    references.push({
        label: "제조사/공급사 웹 검색",
        note: lookupText,
        url: webSearchUrl(`${lookupText} supplier manufacturer product detail`),
        direct: false
    });

    return uniqueReferences(references).slice(0, 6);
}

function supplierDirectory(name) {
    const normalized = String(name || "").toLowerCase().replace(/\s+/g, "");
    if (normalized.includes("엘케이랩") || normalized.includes("lklab")) {
        return {
            id: "lklab",
            name: "엘케이랩코리아",
            homepage: "https://www.lklab.com/",
            domain: "lklab.com",
            contact: "031-573-4952 / info@lklab.com"
        };
    }
    if (normalized.includes("navimro") || normalized.includes("나비엠알오")) {
        return {
            id: "navimro",
            name: "NaviMRO",
            homepage: "https://www.navimro.com/",
            domain: "navimro.com",
            contact: "https://www.navimro.com/customer/customerMain"
        };
    }
    if (
            normalized.includes("merck")
            || normalized.includes("sigma")
            || normalized.includes("sigmaaldrich")
            || normalized.includes("sigma-aldrich")
            || normalized.includes("aldrich")
            || normalized.includes("sial")
            || normalized.includes("supelco")
    ) {
        return {
            id: "merck",
            name: "Merck / Sigma-Aldrich",
            homepage: "https://www.sigmaaldrich.com/KR/ko",
            domain: "sigmaaldrich.com",
            contact: "https://www.sigmaaldrich.com/KR/ko/support/customer-support"
        };
    }
    return null;
}

function productLookupText(hit, option) {
    return uniqueValues([
        option?.model,
        option?.catno,
        option?.description,
        hit?.name,
        hit?.maker,
        hit?.brand
    ]).join(" ");
}

function webSearchUrl(query) {
    return `https://www.google.com/search?q=${encodeURIComponent(String(query || "").trim())}`;
}

function uniqueReferences(references) {
    const seen = new Set();
    return safeArray(references).filter((reference) => {
        if (!reference?.url || seen.has(reference.url)) {
            return false;
        }
        seen.add(reference.url);
        return true;
    });
}

function selectedCandidate(decision, hits, structured = currentResult?.structured_inquiry || {}) {
    const values = safeArray(hits);
    const selectedItemId = decision.selected_item_id || decision.selectedItemId || "";
    const hit = values.find((item) => String(item.item_id || item.itemId || "") === String(selectedItemId)) || values[0] || null;
    const codes = safeArray(structured.product_codes).map((code) => String(code).toLowerCase());
    const options = safeArray(hit?.matched_options);
    const option = options.find((candidate) => {
        const text = [candidate.model, candidate.catno, candidate.description].filter(Boolean).join(" ").toLowerCase();
        return codes.some((code) => text.includes(code));
    }) || options[0] || null;
    return {hit, option};
}

function lineItemKey(item, index) {
    return String(index);
}

function getLineItemState(key) {
    const normalizedKey = String(key);
    if (!lineItemStates.has(normalizedKey)) {
        lineItemStates.set(normalizedKey, {
            confirmed: false,
            selectedHit: null,
            selectedOption: null,
            availabilityCheck: null
        });
    }
    return lineItemStates.get(normalizedKey);
}

function lineItemByKey(key) {
    const index = Number(key);
    const values = safeArray(currentResult?.line_items);
    if (!Number.isInteger(index) || index < 0 || index >= values.length) {
        return null;
    }
    return values[index];
}

function lineItemSelectedCandidate(item, state = null) {
    if (state?.selectedHit) {
        return {hit: state.selectedHit, option: state.selectedOption || null};
    }
    return selectedCandidate(item.match_decision || {}, item.product_hits, item.structured_inquiry || {});
}

function lineItemAutomationSummary(items) {
    const values = safeArray(items);
    const confirmed = values.filter((item, index) => getLineItemState(lineItemKey(item, index)).confirmed).length;
    const running = values.filter((item, index) => ["queued", "running"].includes(getLineItemState(lineItemKey(item, index)).availabilityCheck?.status)).length;
    const finished = values.filter((item, index) => ["succeeded", "approved", "needs_review", "failed"].includes(getLineItemState(lineItemKey(item, index)).availabilityCheck?.status)).length;
    return [
        {tone: confirmed === values.length ? "good" : "warn", text: `확정 ${confirmed}/${values.length}`},
        {tone: running ? "info" : "neutral", text: `조회 중 ${running}`},
        {tone: finished === values.length && values.length ? "good" : "neutral", text: `조회 결과 ${finished}/${values.length}`}
    ];
}

function lineItemLookupStatusText(state) {
    const check = state.availabilityCheck;
    if (check?.status) {
        return {
            text: availabilityStatusText(check.status),
            tone: availabilityStatusTone(check.status)
        };
    }
    if (state.confirmed) {
        return {text: "조회 전", tone: "neutral"};
    }
    return {text: "후보 확정 전", tone: "warn"};
}

function customerMessageWithLineItemStatus(baseMessage, items) {
    const values = safeArray(items);
    if (values.length <= 1) {
        return baseMessage;
    }
    const lines = values.map((item, index) => {
        const key = lineItemKey(item, index);
        const state = getLineItemState(key);
        const label = item.label || `품목 ${index + 1}`;
        const check = state.availabilityCheck;
        let status = "담당자 상품 확인 필요";
        if (check?.status === "running" || check?.status === "queued") {
            status = "공급사 재고/납기 확인 중";
        } else if (check?.status === "succeeded" || check?.status === "approved") {
            status = "공급사 조회 결과 확인 완료, 담당자 검토 후 안내 예정";
        } else if (check?.status === "needs_review") {
            status = "공급사 조회 결과 운영자 검토 필요";
        } else if (check?.status === "failed") {
            status = "공급사 조회 재확인 필요";
        } else if (state.confirmed) {
            status = "상품 후보 확정, 공급사 재고/납기 확인 전";
        }
        return `- ${label}: ${status}`;
    });
    return `${baseMessage || ""}\n\n품목별 확인 현황:\n${lines.join("\n")}`.trim();
}

function requestedQuantity(structured) {
    const quantity = safeArray(structured.quantities).find((item) => Number(item?.amount) > 0);
    return quantity ? Number(quantity.amount) : 0;
}

function confirmationLabel(hit, option, structured) {
    const itemId = hit?.item_id || hit?.itemId || "";
    const quantity = requestedQuantity(structured);
    const optionLabel = [option?.model, option?.catno].filter(Boolean).join("/");
    return [itemId, optionLabel, quantity ? `${formatNumber(quantity)}개` : ""].filter(Boolean).join(" · ") || "확정됨";
}

function renderOperatorTasks(tasks) {
    const values = safeArray(tasks);
    if (!values.length) {
        return empty("자동 처리 태스크 없음");
    }
    return values.map((task) => (
        `<article class="task-card">
            <div class="hit-title">
                <strong>${escapeHtml(task.title || "태스크")}</strong>
                ${badge(taskStatusTone(task.status), taskStatusText(task.status))}
            </div>
            <p>${escapeHtml(task.detail || "-")}</p>
            <div class="tag-wrap">
                ${chip(taskCategoryText(task.category), "neutral")}
                ${task.automated ? chip("자동 생성", "info") : ""}
            </div>
        </article>`
    )).join("");
}

function renderQuoteLineItems(items) {
    const values = safeArray(items);
    if (!values.length) {
        return empty("품목표 없음");
    }
    return values.map((item) => (
        `<article class="quote-line">
            <div class="hit-title">
                <strong>${escapeHtml(item.label || "품목")}</strong>
                ${badge(statusTone(item.match_status), statusText(item.match_status))}
            </div>
            <p class="line-item-text">${escapeHtml(item.source_text || "")}</p>
            <div class="request-grid quote-line-grid">
                ${quoteLineRow("선택 후보", item.selected_name || "후보 없음")}
                ${quoteLineRow("상품 코드", safeArray(item.product_codes).join(", ") || "-")}
                ${quoteLineRow("수량", safeArray(item.quantities).join(", ") || "-")}
                ${quoteLineRow("요청 조건", safeArray(item.requested_outputs).map(intentText).join(", ") || "-")}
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

function renderLineItems(items) {
    const values = safeArray(items);
    if (!values.length) {
        return empty("품목 분해 없음");
    }
    return values.map((item, index) => {
        const decision = item.match_decision || {};
        const hits = safeArray(item.product_hits);
        const topHit = hits[0] || {};
        const state = getLineItemState(lineItemKey(item, index));
        const lookupStatus = lineItemLookupStatusText(state);
        return `<article class="line-item">
            <div class="hit-title">
                <strong>${escapeHtml(item.label || "품목")}</strong>
                ${badge(statusTone(decision.status), statusText(decision.status))}
                ${badge(state.confirmed ? "good" : "warn", state.confirmed ? "후보 확정" : "후보 미확정")}
                ${badge(lookupStatus.tone, lookupStatus.text)}
            </div>
            <p class="line-item-text">${escapeHtml(item.text || "")}</p>
            <div class="summary-grid compact-grid">
                ${summaryMetric("선택 후보", decision.selected_name || topHit.name || "후보 없음")}
                ${summaryMetric("신뢰도", `${Math.round((decision.confidence || 0) * 100)}%`)}
                ${summaryMetric("검토", item.requires_operator_review ? "필요" : "낮음")}
                ${summaryMetric("조회", lookupStatus.text)}
            </div>
            <div class="line-item-columns">
                <div>
                    <h3>후보</h3>
                    ${renderCompactHits(hits)}
                </div>
                <div>
                    <h3>확인</h3>
                    ${renderList("누락 정보", item.missing_info)}
                    ${renderList("고객 확인 질문", item.follow_up_questions)}
                </div>
            </div>
        </article>`;
    }).join("");
}

function renderCompactHits(hits) {
    const values = safeArray(hits).slice(0, 3);
    if (!values.length) {
        return empty("후보 없음");
    }
    return `<div class="compact-hit-list">${values.map((hit) => {
        const itemId = hit.item_id || hit.itemId || "";
        return `<a class="compact-hit" href="${escapeAttr(kolabshopProductUrl(itemId))}" target="_blank" rel="noopener noreferrer">
            <strong>${escapeHtml(hit.name || "-")}</strong>
            <span>${escapeHtml(itemId || "-")} · 점수 ${escapeHtml(String(hit.score ?? 0))}</span>
        </a>`;
    }).join("")}</div>`;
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

function statusToneByCase(status) {
    return {
        new: "neutral",
        checking: "info",
        waiting_customer: "warn",
        quoting: "info",
        done: "good"
    }[status] || "neutral";
}

function statusLabel(status) {
    return caseStatuses[status] || status || "상태 없음";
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

function availabilityStatusText(status) {
    return {
        queued: "대기",
        running: "조회 중",
        succeeded: "조회 완료",
        needs_review: "검토 필요",
        failed: "조회 실패",
        approved: "승인됨"
    }[status] || "대기";
}

function availabilityStatusTone(status) {
    return {
        queued: "neutral",
        running: "info",
        succeeded: "good",
        needs_review: "warn",
        failed: "danger",
        approved: "good"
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
        llm_enhanced: "LLM 보강",
        llm_assisted: "LLM 보조",
        llm_failed_fallback: "LLM 실패 대체",
        heuristic_fallback: "규칙 기반"
    }[mode] || "규칙 기반";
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
        sample_moq: "샘플/MOQ",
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

function formatDateTime(value) {
    if (!value) {
        return "-";
    }
    return new Date(value).toLocaleString("ko-KR", {
        month: "2-digit",
        day: "2-digit",
        hour: "2-digit",
        minute: "2-digit"
    });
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
