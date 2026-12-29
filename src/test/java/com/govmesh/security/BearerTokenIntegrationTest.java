package com.govmesh.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"govmesh.worker-enabled=false","govmesh.api-token=0123456789abcdef0123456789abcdef","govmesh.hsts-enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("demo")
class BearerTokenIntegrationTest {
    private static final String TOKEN="0123456789abcdef0123456789abcdef";
    @Autowired MockMvc mvc;

    @Test
    void tokenProtectedApiAndHealthExemption() throws Exception{
        mvc.perform(get("/api/models"))
           .andExpect(status().isUnauthorized())
           .andExpect(header().string("WWW-Authenticate","Bearer"))
           .andExpect(header().string("Strict-Transport-Security","max-age=31536000; includeSubDomains"));
        mvc.perform(get("/api/models").header("Authorization","Bearer wrong-token-wrong-token-wrong-tok"))
           .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/models").header("Authorization","Bearer "+TOKEN))
           .andExpect(status().isOk());
        mvc.perform(get("/api/health")).andExpect(status().isOk());
        mvc.perform(get("/")).andExpect(status().isOk());
        mvc.perform(get("/index.html")).andExpect(status().isOk());
        mvc.perform(get("/app.js")).andExpect(status().isOk());
        mvc.perform(get("/styles.css")).andExpect(status().isOk());
        mvc.perform(get("/api/does-not-exist")).andExpect(status().isUnauthorized());
    }
}
