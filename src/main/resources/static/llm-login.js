(function () {
    const statusBadge = document.querySelector("#llmStatus");
    const loginButton = document.querySelector("#llmLoginButton");
    const loginPanel = document.querySelector("#llmLoginPanel");

    if (!statusBadge || !loginButton || !loginPanel) {
        return;
    }

    loginButton.addEventListener("click", startCodexLogin);
    refreshLlmStatus();

    async function refreshLlmStatus() {
        try {
            const response = await fetch("/api/llm/status");
            if (!response.ok) {
                throw new Error(`HTTP ${response.status}`);
            }
            const status = await response.json();
            renderStatus(status);
            if (status.codex_login_active) {
                setTimeout(refreshLlmStatus, 3000);
            }
        } catch (error) {
            statusBadge.className = "badge danger";
            statusBadge.textContent = "LLM 상태 오류";
        }
    }

    async function startCodexLogin() {
        loginButton.disabled = true;
        statusBadge.className = "badge warn";
        statusBadge.textContent = "Codex 로그인 시작";
        try {
            const response = await fetch("/api/llm/codex-login", {method: "POST"});
            if (!response.ok) {
                throw new Error(`HTTP ${response.status}`);
            }
            const result = await response.json();
            loginPanel.hidden = false;
            loginPanel.textContent = [result.message, result.output].filter(Boolean).join("\n\n");
            refreshLlmStatus();
            pollAfterLogin();
        } catch (error) {
            loginPanel.hidden = false;
            loginPanel.textContent = "Codex 로그인을 시작하지 못했습니다.";
            statusBadge.className = "badge danger";
            statusBadge.textContent = "로그인 실패";
        } finally {
            loginButton.disabled = false;
        }
    }

    function pollAfterLogin() {
        let attempts = 0;
        const timer = setInterval(async () => {
            attempts += 1;
            await refreshLlmStatus();
            if (statusBadge.dataset.loggedIn === "true" || attempts >= 20) {
                clearInterval(timer);
            }
        }, 3000);
    }

    function renderStatus(status) {
        statusBadge.dataset.loggedIn = String(Boolean(status.codex_logged_in));
        if (status.provider === "codex-cli" && status.codex_logged_in) {
            statusBadge.className = "badge good";
            statusBadge.textContent = "LLM: Codex OAuth";
            loginPanel.hidden = true;
            return;
        }
        if (status.http_configured) {
            statusBadge.className = "badge good";
            statusBadge.textContent = "LLM: API key";
            return;
        }
        if (status.codex_login_active) {
            statusBadge.className = "badge warn";
            statusBadge.textContent = "Codex 로그인 대기";
            if (status.login_output) {
                loginPanel.hidden = false;
                loginPanel.textContent = status.login_output;
            }
            return;
        }
        statusBadge.className = "badge neutral";
        statusBadge.textContent = "LLM: 휴리스틱";
    }
})();
