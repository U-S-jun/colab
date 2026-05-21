package com.colab.kolabshop.controller;

import com.colab.kolabshop.dto.CodexLoginResponse;
import com.colab.kolabshop.dto.LlmStatusResponse;
import com.colab.kolabshop.service.LlmAssistService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.InetAddress;

@RestController
public class LlmController {
    private final LlmAssistService llmAssistService;

    public LlmController(LlmAssistService llmAssistService) {
        this.llmAssistService = llmAssistService;
    }

    @GetMapping("/api/llm/status")
    public LlmStatusResponse status() {
        return llmAssistService.status();
    }

    @PostMapping("/api/llm/codex-login")
    public CodexLoginResponse startCodexLogin(HttpServletRequest request) {
        if (!isLocalRequest(request)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Codex login is local-only.");
        }
        return llmAssistService.beginCodexLogin();
    }

    private boolean isLocalRequest(HttpServletRequest request) {
        String remoteAddress = request.getRemoteAddr();
        if (remoteAddress == null || remoteAddress.isBlank()) {
            return false;
        }
        try {
            InetAddress address = InetAddress.getByName(remoteAddress);
            return address.isAnyLocalAddress() || address.isLoopbackAddress();
        } catch (Exception exception) {
            return "0:0:0:0:0:0:0:1".equals(remoteAddress) || "::1".equals(remoteAddress) || "127.0.0.1".equals(remoteAddress);
        }
    }
}
