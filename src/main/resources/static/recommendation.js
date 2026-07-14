const recommendationForm = document.querySelector("#recommendationForm");
const recommendationMessage = document.querySelector("#recommendationMessage");
const recommendationLimit = document.querySelector("#recommendationLimit");
const recommendationMeta = document.querySelector("#recommendationMeta");
const recommendationError = document.querySelector("#recommendationError");
const recommendationStatus = document.querySelector("#recommendationStatus");
const recommendationSummary = document.querySelector("#recommendationSummary");
const recommendationQuestions = document.querySelector("#recommendationQuestions");
const recommendationResults = document.querySelector("#recommendationResults");
const recommendationActions = document.querySelector("#recommendationActions");

let currentRecommendationId = "";
let currentRecommendations = [];

recommendationForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    await previewRecommendations();
});

document.querySelectorAll("[data-sample]").forEach((button) => {
    button.addEventListener("click", async () => {
        recommendationMessage.value = button.dataset.sample;
        await previewRecommendations();
    });
});

document.addEventListener("click", async (event) => {
    const button = event.target.closest("[data-record-recommendation]");
    if (!button) {
        return;
    }
    const index = Number(button.dataset.recordRecommendation);
    const candidate = currentRecommendations[index];
    if (!candidate) {
        return;
    }
    await recordRecommendationEvent("select_candidate", candidate);
    button.textContent = "선택 기록됨";
    button.disabled = true;
});

loadRecommendationMeta();

async function loadRecommendationMeta() {
    try {
        const response = await fetch("/api/meta");
        const meta = await response.json();
        recommendationMeta.textContent = `상품 ${formatNumber(meta.product_count)}개 · 벡터 ${formatNumber(meta.vector_record_count)}개`;
    } catch (error) {
        recommendationMeta.textContent = "Catalog unavailable";
        recommendationMeta.className = "badge danger";
    }
}

async function previewRecommendations() {
    if (!recommendationMessage.value.trim()) {
        recommendationError.textContent = "실험 상황이나 상품 조건을 입력하세요.";
        return;
    }
    recommendationError.textContent = "";
    recommendationStatus.className = "badge neutral";
    recommendationStatus.textContent = "분석 중";
    setBusy(true);
    try {
        const response = await fetch("/api/recommendations/preview", {
            method: "POST",
            headers: {"Content-Type": "application/json"},
            body: JSON.stringify({
                message: recommendationMessage.value.trim(),
                limit: Number(recommendationLimit.value)
            })
        });
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        renderRecommendations(await response.json());
    } catch (error) {
        console.error("Recommendation preview failed", error);
        recommendationStatus.className = "badge danger";
        recommendationStatus.textContent = "실패";
        recommendationSummary.innerHTML = empty("추천 후보를 생성하지 못했습니다.");
        recommendationResults.innerHTML = "";
        recommendationQuestions.innerHTML = "";
        recommendationActions.innerHTML = "";
    } finally {
        setBusy(false);
    }
}

function renderRecommendations(response) {
    currentRecommendationId = response.recommendation_id || "";
    currentRecommendations = safeArray(response.recommendations);
    if (!currentRecommendations.length) {
        currentRecommendations = safeArray(response.candidates);
    }
    recommendationStatus.className = `badge ${currentRecommendations.length ? "good" : "warn"}`;
    recommendationStatus.textContent = currentRecommendations.length ? `${currentRecommendations.length}개 후보` : "후보 없음";
    recommendationSummary.innerHTML = [
        `<div class="summary-line">${escapeHtml(response.query_summary || scenarioText(response.scenario))}</div>`,
        `<div class="summary-grid compact-grid">
            ${summaryMetric("추천 방식", assistModeText(response.assist_mode))}
            ${summaryMetric("매칭 상태", statusText(response.match_decision?.status))}
            ${summaryMetric("견적 전환", response.ready_for_quote_request || response.recommendable ? "가능" : "보완 필요")}
            ${summaryMetric("운영자 확인", safeArray(response.warnings).length ? "필요" : "낮음")}
        </div>`
    ].join("");
    recommendationQuestions.innerHTML = renderList(response.clarifying_questions, "추천 전 필수 추가 질문 없음")
            + renderList(response.follow_up_questions, "견적 전환용 추가 질문 없음");
    recommendationActions.innerHTML = renderList(response.next_actions, "다음 액션 없음");
    recommendationResults.innerHTML = renderRecommendationCards(currentRecommendations);
}

function renderRecommendationCards(candidates) {
    if (!candidates.length) {
        return empty("현재 카탈로그에서 추천 후보를 찾지 못했습니다. 상품명, Cat.No, 사용 목적, 필수 규격을 더 구체적으로 입력해 주세요.");
    }
    return candidates.map((candidate, index) => {
        const option = candidate.matched_option;
        const optionText = option ? `${option.catno || candidate.cat_no || option.model || "옵션"} · ${option.description || option.model || ""}` : "대표 옵션 확인 필요";
        const price = candidate.price > 0 ? `${formatNumber(candidate.price)}원` : "가격 확인";
        const stock = candidate.sold_out || candidate.stock_qty <= 0 ? "재고 확인 필요" : "샘플 재고 메타데이터";
        const label = candidate.recommendation_label || recommendationTypeText(candidate.recommendation_type);
        return `<article class="recommendation-card">
            <div class="hit-title">
                <strong>${escapeHtml(candidate.name || "-")}</strong>
                <span class="badge ${candidate.operator_review_required ? "warn" : "good"}">${escapeHtml(label)}</span>
            </div>
            <div class="hit-meta">
                ${chip(`ID ${candidate.item_id || "-"}`)}
                ${candidate.cat_no ? chip(`Cat.No ${candidate.cat_no}`) : ""}
                ${chip(candidate.category || "미분류")}
                ${chip(candidate.maker || candidate.brand || "제조사 확인")}
                ${chip(price)}
                ${chip(stock, candidate.sold_out ? "danger" : "neutral")}
            </div>
            <p class="option-preview">${escapeHtml(optionText)}</p>
            <div class="recommendation-columns">
                <div>
                    <h4>추천 이유</h4>
                    ${renderList(candidate.recommendation_reasons || candidate.reasons, "추천 근거 없음")}
                </div>
                <div>
                    <h4>확인할 차이</h4>
                    ${renderList(candidate.differences, "큰 차이 없음")}
                </div>
            </div>
            <div class="tag-wrap">${safeArray(candidate.actions).map((action) => chip(actionText(action), "info")).join("")}</div>
            <div class="recommendation-cautions">${renderList(candidate.cautions, "주의사항 없음")}</div>
            <div class="card-actions">
                <a class="external-link" href="${escapeAttr(candidate.product_url)}" target="_blank" rel="noopener noreferrer">상품 페이지</a>
                <button type="button" class="secondary compact" data-record-recommendation="${index}">후보 선택 기록</button>
            </div>
        </article>`;
    }).join("");
}

async function recordRecommendationEvent(action, candidate) {
    if (!currentRecommendationId || !candidate) {
        return;
    }
    try {
        await fetch(`/api/recommendations/${encodeURIComponent(currentRecommendationId)}/events`, {
            method: "POST",
            headers: {"Content-Type": "application/json"},
            body: JSON.stringify({
                event_type: action,
                customer_action: action,
                candidate_item_id: candidate.item_id || "",
                candidate_option_id: candidate.option_id || "",
                metadata: {
                    rank: candidate.rank,
                    candidate_name: candidate.name || ""
                }
            })
        });
    } catch (error) {
        console.debug("Recommendation event recording failed", error);
    }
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

function setBusy(isBusy) {
    recommendationForm.querySelectorAll("button, textarea, select").forEach((element) => {
        element.disabled = isBusy;
    });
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

function scenarioText(scenario) {
    return {
        catalog_match: "입력 내용과 직접 매칭되는 카탈로그 후보를 찾았습니다.",
        purpose_based_recommendation: "고객 상황과 상품 묘사를 기준으로 추천 후보를 만들었습니다.",
        sold_out_or_zero_stock: "품절 또는 재고 0 가능성이 있어 대체 검토 후보를 함께 봅니다.",
        needs_clarification: "후보 신뢰도가 낮거나 복수 후보가 유사해 고객 확인이 필요합니다.",
        no_catalog_candidate: "현재 카탈로그에서 유의미한 추천 후보를 찾지 못했습니다."
    }[scenario] || "추천 후보를 확인합니다.";
}

function recommendationTypeText(type) {
    return {
        primary_candidate: "유사 규격 후보",
        alternative_candidate: "대체 검토 후보",
        review_required_candidate: "대체 검토 후보"
    }[type] || "추천 후보";
}

function actionText(action) {
    return {
        quote_request: "견적 요청",
        operator_review: "운영자 확인",
        change_conditions: "조건 변경"
    }[action] || action || "액션";
}

function assistModeText(mode) {
    return {
        recommendation_heuristic: "추천 전용 규칙",
        heuristic_fallback: "규칙 기반",
        llm_assisted: "LLM 구조화",
        llm_enhanced: "LLM 보강"
    }[mode] || mode || "추천 전용 규칙";
}

function safeArray(value) {
    return Array.isArray(value) ? value : [];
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
