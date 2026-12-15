package com.sizylift.backend.admin.controller;

import com.sizylift.backend.admin.service.AdminMetricsService;
import com.sizylift.backend.admin.service.AdminRuntimeService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/api/v2/admin", "/api/v2/admin/{product:food}"})
@Validated
public class AdminMonitoringController {
    private final AdminMetricsService metrics;
    private final AdminRuntimeService runtime;

    public AdminMonitoringController(AdminMetricsService metrics, AdminRuntimeService runtime) {
        this.metrics = metrics;
        this.runtime = runtime;
    }

    @GetMapping("/metrics")
    public AdminMetricsService.Metrics metrics(@PathVariable(required = false) String product,
            @RequestParam(defaultValue = "1h") String period,
            @RequestParam(defaultValue = "false") boolean detail) {
        return metrics.metrics(product != null, period, detail);
    }

    @GetMapping("/containers")
    public AdminRuntimeService.Containers containers(@PathVariable(required = false) String product) {
        return runtime.containers(product != null);
    }

    @GetMapping("/containers/{id}/logs")
    public AdminRuntimeService.Logs logs(@PathVariable(required = false) String product,
            @PathVariable @Size(max = 64) String id,
            @RequestParam(defaultValue = "1h") String period,
            @RequestParam(defaultValue = "200") @Min(1) @Max(500) int limit) {
        return runtime.logs(product != null, id, period, limit);
    }
}
