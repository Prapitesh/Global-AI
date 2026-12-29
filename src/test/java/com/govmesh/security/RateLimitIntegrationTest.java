package com.govmesh.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"govmesh.worker-enabled=false","govmesh.rate-limit.requests-per-minute=2","govmesh.rate-limit.mutations-per-minute=1"})
@AutoConfigureMockMvc
@ActiveProfiles("demo")
class RateLimitIntegrationTest {
    @Autowired MockMvc mvc;

    @Test
    void thirdRequestIsThrottledWithRetryAfter() throws Exception{
        mvc.perform(get("/api/models")).andExpect(status().isOk());
        mvc.perform(get("/api/models")).andExpect(status().isOk());
        mvc.perform(get("/api/models"))
           .andExpect(status().isTooManyRequests())
           .andExpect(header().exists("Retry-After"))
           .andExpect(jsonPath("$.error").value("Rate limit exceeded"));
        mvc.perform(get("/api/health")).andExpect(status().isOk());
    }
}
