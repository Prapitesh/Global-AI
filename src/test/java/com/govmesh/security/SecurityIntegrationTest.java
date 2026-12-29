package com.govmesh.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"govmesh.worker-enabled=false"})
@AutoConfigureMockMvc
@ActiveProfiles("demo")
class SecurityIntegrationTest {
    @Autowired MockMvc mvc;

    @Test
    void healthCarriesSecurityHeadersWithoutAuth() throws Exception{
        mvc.perform(get("/api/health"))
           .andExpect(status().isOk())
           .andExpect(header().string("X-Content-Type-Options","nosniff"))
           .andExpect(header().string("X-Frame-Options","DENY"))
           .andExpect(header().string("Content-Security-Policy","default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"))
           .andExpect(header().string("Referrer-Policy","no-referrer"))
           .andExpect(header().string("Cache-Control","no-store"))
           .andExpect(header().string("Cross-Origin-Resource-Policy","same-origin"));
    }

    @Test
    void readinessIsPublicAndReportsWorkerDisabledAsNotReady() throws Exception{
        mvc.perform(get("/api/health/ready"))
           .andExpect(status().isServiceUnavailable())
           .andExpect(jsonPath("$.status").value("NOT_READY"))
           .andExpect(jsonPath("$.database").value("UP"))
           .andExpect(jsonPath("$.capacity").value(8))
           .andExpect(jsonPath("$.workerEnabled").value(false));
    }

    @Test
    void crossOriginRequestRejectedUnlessSameOrigin() throws Exception{
        mvc.perform(get("/api/models").header("Origin","https://evil.example"))
           .andExpect(status().isForbidden())
           .andExpect(jsonPath("$.error").value("Cross-origin request blocked"));
        mvc.perform(get("/api/models").header("Origin","http://localhost"))
           .andExpect(status().isOk());
    }

    @Test
    void oversizedBodyReturns413() throws Exception{
        String body="{\"taskType\":\"JAVA_SECOND_LARGEST\",\"prompt\":\""+"x".repeat(17_000)+"\"}";
        mvc.perform(post("/api/workflows").contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key",UUID.randomUUID().toString()).content(body))
           .andExpect(status().isPayloadTooLarge())
           .andExpect(jsonPath("$.error").value("Request too large"));
    }

    @Test
    void nonJsonBodyReturns415() throws Exception{
        mvc.perform(post("/api/workflows").contentType(MediaType.TEXT_PLAIN)
                .header("Idempotency-Key",UUID.randomUUID().toString()).content("prompt=test"))
           .andExpect(status().isUnsupportedMediaType())
           .andExpect(jsonPath("$.error").value("Request body must be application/json"));
    }

    @Test
    void malformedJsonReturnsSanitized400() throws Exception{
        String body=mvc.perform(post("/api/workflows").contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key",UUID.randomUUID().toString()).content("{\"taskType\":"))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.error").value("Malformed request body"))
           .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains("Exception"));
        assertFalse(body.contains("org.springframework"));
        assertFalse(body.contains("trace"));
    }

    @Test
    void unsupportedTaskTypeReturnsSafeMessage() throws Exception{
        String body="{\"taskType\":\"NOT_A_TASK\",\"difficulty\":\"EASY\",\"preference\":\"QUALITY\",\"privacyMode\":\"OFFLINE\",\"prompt\":\"x\",\"maxTokens\":1000,\"maxAttempts\":1,\"timeoutMs\":5000}";
        String response=mvc.perform(post("/api/workflows").contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key",UUID.randomUUID().toString()).content(body))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.error").value("Unsupported taskType"))
           .andReturn().getResponse().getContentAsString();
        assertFalse(response.contains("TaskContract"));
    }

    @Test
    void unknownRouteAndWrongMethodReturnJsonErrors() throws Exception{
        mvc.perform(get("/api/does-not-exist"))
           .andExpect(status().isNotFound())
           .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
           .andExpect(jsonPath("$.error").value("Not found"));
        mvc.perform(delete("/api/health"))
           .andExpect(status().isMethodNotAllowed())
           .andExpect(jsonPath("$.error").value("Method not allowed"));
    }

    @Test
    void invalidEventCursorReturnsSanitized400() throws Exception{
        mvc.perform(get("/api/workflows/any/events").header("Last-Event-ID","not-a-number"))
           .andExpect(status().isBadRequest())
           .andExpect(jsonPath("$.error").isString());
    }

    @Test
    void emptyPostBodyIsNotRejectedAsUnsupportedMediaType() throws Exception{
        mvc.perform(post("/api/workflows/not-found/cancel"))
           .andExpect(status().isNotFound());
    }

    @Test
    void eventStreamClientsStillGetJsonErrors() throws Exception{
        mvc.perform(get("/api/workflows/not-found/events").accept(MediaType.TEXT_EVENT_STREAM))
           .andExpect(status().isNotFound())
           .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
           .andExpect(jsonPath("$.error").value("Resource not found"));
        mvc.perform(get("/api/workflows/not-found/events").header("Last-Event-ID","abc").accept(MediaType.TEXT_EVENT_STREAM))
           .andExpect(status().isBadRequest())
           .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
           .andExpect(jsonPath("$.error").value("Invalid parameter"));
    }

    @Test
    void unsupportedAcceptTypeReturnsJson406() throws Exception{
        mvc.perform(get("/api/models").accept(MediaType.APPLICATION_XML))
           .andExpect(status().isNotAcceptable())
           .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
           .andExpect(jsonPath("$.error").value("Not acceptable"));
    }
}
