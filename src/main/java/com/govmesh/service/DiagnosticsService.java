package com.govmesh.service;

import com.govmesh.dto.DiagnosticsResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
public class DiagnosticsService {
    private final boolean fixture;
    private final boolean docker;
    private final String dockerCommand;
    static final String JAVA_IMAGE = "eclipse-temurin:21-jdk";
    static final String EXECUTION_LIMITS = "network=none, memory=256m, cpus=1, pids=64, nofile=256, read-only rootfs, no-new-privileges, cap-drop=ALL, tmpfs /tmp 32m, timeout<=20s";

    public DiagnosticsService(@Value("${govmesh.fixture}") boolean fixture,
                              @Value("${govmesh.docker}") boolean docker,
                              @Value("${govmesh.docker-command:docker}") String dockerCommand) {
        this.fixture = fixture;
        this.docker = docker;
        this.dockerCommand = dockerCommand;
    }

    public DiagnosticsResponse get() {
        boolean dockerAvailable = false;
        boolean imagePresent = false;
        Map<String, String> notes = new LinkedHashMap<>();
        notes.put("verifier", "Fixed-contract Java verifier; not proof of arbitrary-code safety.");
        notes.put("evidence", "Separate simulated fixture evidence from real provider/verifier evidence.");
        if (!docker) {
            notes.put("docker", "Disabled by configuration (govmesh.docker=false). Verification will be UNKNOWN.");
        } else {
            dockerAvailable = canRun(dockerCommand, "version", "--format", "{{.Server.Version}}");
            imagePresent = dockerAvailable && canRun(dockerCommand, "image", "inspect", JAVA_IMAGE);
            if (!dockerAvailable) notes.put("docker", "Docker command unavailable or daemon unreachable.");
            if (dockerAvailable && !imagePresent) notes.put("image", "Java image not present locally. Pull " + JAVA_IMAGE + ".");
        }
        if (fixture) notes.put("mode", "Fixture mode uses simulated outcomes; do not treat as model-quality evidence.");
        return new DiagnosticsResponse(fixture, docker, dockerCommand, JAVA_IMAGE, dockerAvailable, imagePresent,
                true, EXECUTION_LIMITS, notes);
    }

    private boolean canRun(String... command) {
        try {
            Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            boolean finished = p.waitFor(4, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                return false;
            }
            try (InputStream in = p.getInputStream()) {
                in.readNBytes(256); // drain
            }
            return p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
