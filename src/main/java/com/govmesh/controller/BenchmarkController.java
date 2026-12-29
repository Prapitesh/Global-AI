package com.govmesh.controller;
import com.govmesh.dto.*;
import com.govmesh.service.BenchmarkService;
import com.govmesh.security.ApiSecurityFilter;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/benchmarks/comparisons")
public class BenchmarkController {
    private final BenchmarkService service;
    public BenchmarkController(BenchmarkService service){this.service=service;}
    @PostMapping public ResponseEntity<WorkflowAccepted> create(@Valid @RequestBody BenchmarkRequest request,
            @RequestAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE) String owner){return ResponseEntity.accepted().body(new WorkflowAccepted(service.submit(request,owner)));}
    @PostMapping("/strategies") public ResponseEntity<WorkflowAccepted> createStrategies(@Valid @RequestBody BenchmarkRequest request,
            @RequestAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE) String owner){return ResponseEntity.accepted().body(new WorkflowAccepted(service.submitStrategy(request,owner)));}
    @GetMapping("/{id}") public BenchmarkComparison get(@PathVariable String id,@RequestAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE) String owner,
            @RequestAttribute(ApiSecurityFilter.ROLE_ATTRIBUTE) String role){return service.get(id,owner,"ADMIN".equals(role));}
}
