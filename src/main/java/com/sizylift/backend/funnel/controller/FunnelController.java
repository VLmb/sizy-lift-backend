package com.sizylift.backend.funnel.controller;

import com.sizylift.backend.funnel.dto.FunnelEvent;
import com.sizylift.backend.funnel.service.FunnelService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class FunnelController {
    public static final String PATH = "/api/v2/funnel";
    private final FunnelService service;

    public FunnelController(FunnelService service) {
        this.service = service;
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> record(@Valid @RequestBody FunnelEvent event, HttpServletRequest request) {
        return service.accept(event, request.getRemoteAddr())
                ? ResponseEntity.noContent().build() : ResponseEntity.status(429).build();
    }

    @GetMapping("/api/v2/admin/funnel")
    public List<Map<String, Object>> report(@RequestParam LocalDate from, @RequestParam LocalDate to,
            @RequestParam(required = false) FunnelEvent.Device device,
            @RequestParam(defaultValue = "") @Pattern(regexp = FunnelEvent.TAG) String source,
            @RequestParam(defaultValue = "") @Pattern(regexp = FunnelEvent.TAG) String campaign) {
        return service.report(from, to, device, source, campaign);
    }
}
