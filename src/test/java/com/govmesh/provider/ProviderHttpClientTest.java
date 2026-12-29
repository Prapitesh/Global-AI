package com.govmesh.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ProviderHttpClientTest {
    private HttpServer server;
    private int port;

    @BeforeEach
    void start() throws IOException{
        server=HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(),0),0);
        server.createContext("/ok",exchange->{
            byte[] body="{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/big",exchange->{
            byte[] body=("{\"x\":\""+"a".repeat(300_000)+"\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/big-chunked",exchange->{
            exchange.sendResponseHeaders(200,0);
            byte[] chunk=new byte[8192];
            Arrays.fill(chunk,(byte)'a');
            for(int i=0;i<40;i++)exchange.getResponseBody().write(chunk);
            exchange.close();
        });
        server.createContext("/error",exchange->{
            exchange.sendResponseHeaders(500,-1);
            exchange.close();
        });
        server.start();
        port=server.getAddress().getPort();
    }

    @AfterEach
    void stop(){
        server.stop(0);
    }

    private ProviderHttpClient client(){
        return new ProviderHttpClient(new ObjectMapper());
    }

    private String url(String path){
        return "http://127.0.0.1:"+port+path;
    }

    @Test
    void parsesSmallResponse() throws Exception{
        assertTrue(client().get(url("/ok"),2000).path("ok").asBoolean());
    }

    @Test
    void rejectsOversizedDeclaredResponse(){
        var error=assertThrows(IllegalStateException.class,()->client().get(url("/big"),2000));
        assertEquals("Provider response too large",error.getMessage());
    }

    @Test
    void rejectsOversizedUnboundedStreamedResponse(){
        var error=assertThrows(IllegalStateException.class,()->client().get(url("/big-chunked"),2000));
        assertEquals("Provider response too large",error.getMessage());
    }

    @Test
    void non2xxBecomesProviderHttpError(){
        var error=assertThrows(IllegalStateException.class,()->client().get(url("/error"),2000));
        assertEquals("Provider HTTP 500",error.getMessage());
    }

    @Test
    void recordsProviderReportedInputAndOutputUsageSeparately(){
        var usage=new ObjectMapper().createObjectNode().put("prompt_tokens",125).put("completion_tokens",40).put("total_tokens",165);
        assertEquals(125,ProviderHttpClient.usageCount(usage,"prompt_tokens"));
        assertEquals(40,ProviderHttpClient.usageCount(usage,"completion_tokens"));
        assertNull(ProviderHttpClient.usageCount(new ObjectMapper().createObjectNode().put("prompt_tokens",-1),"prompt_tokens"));
        var reply=ProviderHttpClient.reply("candidate",125,40,165,System.nanoTime());
        assertEquals(125,reply.inputTokens());
        assertEquals(40,reply.outputTokens());
        assertEquals(165,reply.tokens());
    }
}
