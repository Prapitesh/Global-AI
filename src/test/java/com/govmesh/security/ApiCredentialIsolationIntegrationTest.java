package com.govmesh.security;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "spring.datasource.url=jdbc:h2:mem:govmesh-credential-it;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "govmesh.worker-enabled=false",
        "govmesh.require-auth=true",
        "govmesh.api-credentials=alice:OPERATOR=0123456789abcdef0123456789abcdef;bob:OPERATOR=abcdef0123456789abcdef0123456789;reader:VIEWER=00112233445566778899aabbccddeeff;admin:ADMIN=ffeeddccbbaa99887766554433221100"})
@ActiveProfiles("demo")
class ApiCredentialIsolationIntegrationTest {
    private static final String ALICE="0123456789abcdef0123456789abcdef";
    private static final String BOB="abcdef0123456789abcdef0123456789";
    private static final String READER="00112233445566778899aabbccddeeff";
    private static final String ADMIN="ffeeddccbbaa99887766554433221100";

    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate db;
    @org.springframework.beans.factory.annotation.Value("${local.server.port}") int port;

    private String url(String path){return "http://127.0.0.1:"+port+path;}
    private HttpHeaders headers(String token){
        var headers=new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    @Test
    void namedRolesScopeWorkflowReadsAndPreventCrossOwnerIdempotencyReuse(){
        String key=UUID.randomUUID().toString();
        Map<String,Object> request=Map.of("taskType","JAVA_SECOND_LARGEST","difficulty","EASY",
                "preference","QUALITY","privacyMode","OFFLINE","prompt","owner test",
                "maxTokens",5000,"maxAttempts",1,"timeoutMs",20000);
        var aliceHeaders=headers(ALICE);
        aliceHeaders.set("Idempotency-Key",key);
        var created=rest.exchange(url("/api/workflows"),HttpMethod.POST,
                new HttpEntity<>(request,aliceHeaders),JsonNode.class);
        assertEquals(202,created.getStatusCode().value());
        String id=created.getBody().path("id").asText();

        assertEquals(200,rest.exchange(url("/api/workflows/"+id),HttpMethod.GET,
                new HttpEntity<>(headers(ALICE)),JsonNode.class).getStatusCode().value());
        assertEquals(404,rest.exchange(url("/api/workflows/"+id),HttpMethod.GET,
                new HttpEntity<>(headers(BOB)),JsonNode.class).getStatusCode().value());
        assertEquals(200,rest.exchange(url("/api/workflows/"+id),HttpMethod.GET,
                new HttpEntity<>(headers(ADMIN)),JsonNode.class).getStatusCode().value());
        String modelId=db.queryForObject("select id from model_registry order by id limit 1",String.class);
        db.update("insert into benchmark_runs(id,model_id,task_type,outcome,workflow_id) values (?,?,?,?,?)",
                UUID.randomUUID().toString(),modelId,"JAVA_SECOND_LARGEST","UNKNOWN",id);
        JsonNode aliceBenchmarks=rest.exchange(url("/api/benchmarks"),HttpMethod.GET,
                new HttpEntity<>(headers(ALICE)),JsonNode.class).getBody();
        JsonNode bobBenchmarks=rest.exchange(url("/api/benchmarks"),HttpMethod.GET,
                new HttpEntity<>(headers(BOB)),JsonNode.class).getBody();
        JsonNode adminBenchmarks=rest.exchange(url("/api/benchmarks"),HttpMethod.GET,
                new HttpEntity<>(headers(ADMIN)),JsonNode.class).getBody();
        assertEquals(1,aliceBenchmarks.size());
        assertEquals(0,bobBenchmarks.size());
        assertEquals(1,adminBenchmarks.size());
        var bobHeaders=headers(BOB);
        bobHeaders.set("Idempotency-Key",key);
        assertEquals(409,rest.exchange(url("/api/workflows"),HttpMethod.POST,
                new HttpEntity<>(request,bobHeaders),JsonNode.class).getStatusCode().value());
        assertEquals(403,rest.exchange(url("/api/workflows"),HttpMethod.POST,
                new HttpEntity<>(request,headers(READER)),JsonNode.class).getStatusCode().value());
    }
}
