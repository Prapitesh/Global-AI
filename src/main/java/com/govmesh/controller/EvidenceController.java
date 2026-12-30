package com.govmesh.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.govmesh.service.RealEvidenceService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Read-only evidence replay endpoints. GET requests are protected by the same API auth guard as other reads. */
@RestController
@RequestMapping("/api/evidence")
public class EvidenceController {
    private final RealEvidenceService service;

    public EvidenceController(RealEvidenceService service) {
        this.service = service;
    }

    @GetMapping("/real")
    public Map<String, Object> real() {
        return service.summary();
    }

    @GetMapping(value = "/real/files/{name}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<JsonNode> raw(@PathVariable String name) {
        return service.raw(name)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
