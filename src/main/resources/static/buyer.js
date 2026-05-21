const buyerQuery = document.querySelector("#buyerQuery");
const buyerSearchForm = document.querySelector("#buyerSearchForm");
const buyerError = document.querySelector("#buyerError");
const buyerMeta = document.querySelector("#buyerMeta");
const buyerResults = document.querySelector("#buyerResults");
const resultCount = document.querySelector("#resultCount");

buyerSearchForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    await searchProducts(buyerQuery.value.trim());
});

document.querySelectorAll("[data-query]").forEach((button) => {
    button.addEventListener("click", async () => {
        buyerQuery.value = button.dataset.query;
        await searchProducts(button.dataset.query);
    });
});

loadBuyerMeta();
searchProducts("50ml 코니칼튜브");

async function loadBuyerMeta() {
    try {
        const response = await fetch("/api/meta");
        const meta = await response.json();
        buyerMeta.textContent = `상품 ${formatNumber(meta.product_count)}개`;
    } catch (error) {
        buyerMeta.textContent = "Catalog unavailable";
        buyerMeta.className = "badge danger";
    }
}

async function searchProducts(query) {
    if (!query) {
        buyerError.textContent = "검색어를 입력하세요.";
        return;
    }
    buyerError.textContent = "";
    setSearchBusy(true);
    try {
        const response = await fetch(`/api/search?q=${encodeURIComponent(query)}&limit=8`);
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        const hits = await response.json();
        renderResults(hits);
    } catch (error) {
        buyerError.textContent = "검색 요청을 처리하지 못했습니다.";
    } finally {
        setSearchBusy(false);
    }
}

function renderResults(hits) {
    resultCount.textContent = `${hits.length}개`;
    if (!hits.length) {
        buyerResults.innerHTML = empty("검색 결과 없음. 상품명, 모델명 또는 Cat.No를 다시 입력하세요.");
        return;
    }
    buyerResults.innerHTML = hits.map((hit) => renderHit(hit)).join("");
}

function renderHit(hit) {
    const option = (hit.matched_options || [])[0];
    const optionText = option ? `${option.catno || option.model || "옵션"} · ${option.description || option.model || ""}` : "대표 옵션 확인 필요";
    const price = hit.price > 0 ? `${formatNumber(hit.price)}원` : "가격 확인";
    const productUrl = kolabshopProductUrl(hit.item_id || hit.itemId);
    return `<a class="buyer-hit" href="${escapeAttr(productUrl)}" target="_blank" rel="noopener noreferrer">
        <div class="product-mark">${markText(hit.name)}</div>
        <div class="buyer-hit-main">
            <div class="hit-title">
                <strong>${escapeHtml(hit.name || "-")}</strong>
                <span class="badge info">${escapeHtml(String(hit.score ?? 0))}</span>
            </div>
            <div class="hit-meta">
                ${chip(hit.category || "미분류")}
                ${chip(hit.maker || "제조사 확인")}
                ${chip(price)}
                ${chip("실재고 확인 필요", "warn")}
            </div>
            <p class="option-preview">${escapeHtml(optionText)}</p>
        </div>
    </a>`;
}

function setSearchBusy(isBusy) {
    buyerSearchForm.querySelectorAll("button, input").forEach((element) => {
        element.disabled = isBusy;
    });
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
    return escapeHtml(value);
}
