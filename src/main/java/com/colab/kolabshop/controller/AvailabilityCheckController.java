package com.colab.kolabshop.controller;

import com.colab.kolabshop.dto.AvailabilityCheckRequest;
import com.colab.kolabshop.dto.AvailabilityCheckResponse;
import com.colab.kolabshop.service.AvailabilityCheckService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class AvailabilityCheckController {
    private final AvailabilityCheckService availabilityCheckService;

    public AvailabilityCheckController(AvailabilityCheckService availabilityCheckService) {
        this.availabilityCheckService = availabilityCheckService;
    }

    @PostMapping("/api/availability-checks")
    public AvailabilityCheckResponse create(@Valid @RequestBody AvailabilityCheckRequest request) {
        return availabilityCheckService.create(request);
    }

    @GetMapping("/api/availability-checks/{id}")
    public AvailabilityCheckResponse get(@PathVariable long id) {
        return availabilityCheckService.find(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Availability check not found."));
    }

    @PatchMapping("/api/availability-checks/{id}/approve")
    public AvailabilityCheckResponse approve(@PathVariable long id) {
        return availabilityCheckService.approve(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Availability check not found."));
    }
}
