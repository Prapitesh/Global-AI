package com.govmesh.dto;

import java.util.Map;

public record DiagnosticsResponse(
        boolean fixtureMode,
        boolean dockerEnabled,
        String dockerCommand,
        String javaImage,
        boolean dockerAvailable,
        boolean javaImagePresent,
        boolean networkIsolation,
        String executionLimits,
        Map<String, String> notes
) {}
