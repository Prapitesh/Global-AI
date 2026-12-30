package com.govmesh.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class ApiSecurityFilterTest {
    private static final String TOKEN="0123456789abcdef0123456789abcdef";

    private static ApiSecurityFilter filter(String token,boolean require,boolean hsts,String origins,int general,int mutations){
        return new ApiSecurityFilter(token,require,hsts,origins,general,mutations);
    }

    private static MockHttpServletRequest request(String method,String uri){
        var req=new MockHttpServletRequest(method,uri);
        req.setScheme("http");
        req.setServerName("localhost");
        req.setServerPort(8091);
        req.addHeader("Host","localhost:8091");
        req.setRemoteAddr("127.0.0.1");
        return req;
    }

    @Test
    void weakOrMissingRequiredTokenFailsFast(){
        assertThrows(IllegalStateException.class,()->filter("",true,false,"",100,50));
        assertThrows(IllegalStateException.class,()->filter("a".repeat(31),false,false,"",100,50));
        assertDoesNotThrow(()->filter(TOKEN,true,false,"",100,50));
    }

    @Test
    void loopbackWithoutTokenPassesWithSecurityHeaders() throws Exception{
        var req=request("GET","/api/models");
        var res=new MockHttpServletResponse();
        var chain=new MockFilterChain();
        filter("",false,false,"",100,50).doFilter(req,res,chain);
        assertNotNull(chain.getRequest());
        assertEquals(200,res.getStatus());
        assertEquals("nosniff",res.getHeader("X-Content-Type-Options"));
        assertEquals("DENY",res.getHeader("X-Frame-Options"));
        assertEquals("default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'",res.getHeader("Content-Security-Policy"));
        assertEquals("no-referrer",res.getHeader("Referrer-Policy"));
        assertNotNull(res.getHeader("Permissions-Policy"));
        assertEquals("same-origin",res.getHeader("Cross-Origin-Resource-Policy"));
        assertEquals("same-origin",res.getHeader("Cross-Origin-Opener-Policy"));
        assertEquals("no-store",res.getHeader("Cache-Control"));
        assertNull(res.getHeader("Strict-Transport-Security"));
    }

    @Test
    void hstsOnlyWhenEnabled() throws Exception{
        var res=new MockHttpServletResponse();
        filter("",false,true,"",100,50).doFilter(request("GET","/api/health"),res,new MockFilterChain());
        assertEquals("max-age=31536000; includeSubDomains",res.getHeader("Strict-Transport-Security"));
    }

    @Test
    void remoteClientRejectedWithoutToken() throws Exception{
        var req=request("GET","/api/models");
        req.setRemoteAddr("10.1.2.3");
        var res=new MockHttpServletResponse();
        var chain=new MockFilterChain();
        filter("",false,false,"",100,50).doFilter(req,res,chain);
        assertNull(chain.getRequest());
        assertEquals(403,res.getStatus());
        assertTrue(res.getContentAsString().contains("Remote access requires bearer token authentication"));
        assertNotNull(res.getHeader("Content-Security-Policy"));
    }

    @Test
    void dnsRebindingHostRejectedWithoutToken() throws Exception{
        var req=request("GET","/api/models");
        req.removeHeader("Host");
        req.addHeader("Host","evil.example:8091");
        var res=new MockHttpServletResponse();
        var chain=new MockFilterChain();
        filter("",false,false,"",100,50).doFilter(req,res,chain);
        assertNull(chain.getRequest());
        assertEquals(403,res.getStatus());
        assertTrue(res.getContentAsString().contains("Non-loopback Host"));
    }

    @Test
    void loopbackValuesRecognized(){
        assertTrue(ApiSecurityFilter.isLoopback("127.0.0.1"));
        assertTrue(ApiSecurityFilter.isLoopback("127.10.0.1"));
        assertTrue(ApiSecurityFilter.isLoopback("::1"));
        assertFalse(ApiSecurityFilter.isLoopback("10.0.0.1"));
        assertFalse(ApiSecurityFilter.isLoopback(null));
        assertTrue(ApiSecurityFilter.isLoopbackHost("localhost:8090"));
        assertTrue(ApiSecurityFilter.isLoopbackHost("127.0.0.1"));
        assertTrue(ApiSecurityFilter.isLoopbackHost("[::1]:8091"));
        assertFalse(ApiSecurityFilter.isLoopbackHost("localhost.evil.example"));
        assertFalse(ApiSecurityFilter.isLoopbackHost("127.0.0.1.evil.example"));
        assertFalse(ApiSecurityFilter.isLoopbackHost(""));
    }

    @Test
    void bearerTokenRequiredWhenConfigured() throws Exception{
        var f=filter(TOKEN,true,false,"",100,50);
        var missing=new MockHttpServletResponse();
        f.doFilter(request("GET","/api/models"),missing,new MockFilterChain());
        assertEquals(401,missing.getStatus());
        assertEquals("Bearer",missing.getHeader("WWW-Authenticate"));

        var wrong=request("GET","/api/models");
        wrong.addHeader("Authorization","Bearer "+TOKEN.substring(0,31)+"X");
        var wrongRes=new MockHttpServletResponse();
        f.doFilter(wrong,wrongRes,new MockFilterChain());
        assertEquals(401,wrongRes.getStatus());

        var ok=request("GET","/api/models");
        ok.addHeader("Authorization","Bearer "+TOKEN);
        var okChain=new MockFilterChain();
        f.doFilter(ok,new MockHttpServletResponse(),okChain);
        assertNotNull(okChain.getRequest());

        var healthChain=new MockFilterChain();
        f.doFilter(request("GET","/api/health"),new MockHttpServletResponse(),healthChain);
        assertNotNull(healthChain.getRequest());
    }

    @Test
    void publicFixtureDemoAllowsRemoteRequestsWithoutTokenEvenWhenTokenEnvExists() throws Exception{
        var f=new ApiSecurityFilter(TOKEN,false,false,"https://govmesh-ai-frontend.vercel.app",100,50,"",true,true,true);

        var get=request("GET","/api/models");
        get.setRemoteAddr("10.1.2.3");
        get.removeHeader("Host");
        get.addHeader("Host","govmesh-ai-backend.onrender.com");
        var getChain=new MockFilterChain();
        f.doFilter(get,new MockHttpServletResponse(),getChain);
        assertNotNull(getChain.getRequest());
        assertEquals("legacy",getChain.getRequest().getAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE));
        assertEquals("ADMIN",getChain.getRequest().getAttribute(ApiSecurityFilter.ROLE_ATTRIBUTE));

        var post=request("POST","/api/workflows");
        post.setRemoteAddr("10.1.2.3");
        post.removeHeader("Host");
        post.addHeader("Host","govmesh-ai-backend.onrender.com");
        post.setContentType("application/json");
        post.setContent("{}".getBytes(StandardCharsets.UTF_8));
        var postChain=new MockFilterChain();
        f.doFilter(post,new MockHttpServletResponse(),postChain);
        assertNotNull(postChain.getRequest());
    }

    @Test
    void publicDemoFlagFailsClosedUnlessFixtureAndAuthExplicitlyRelaxed() throws Exception{
        assertThrows(IllegalStateException.class,()->new ApiSecurityFilter(TOKEN,false,false,"",100,50,"",true,true,false));
        assertThrows(IllegalStateException.class,()->new ApiSecurityFilter(TOKEN,true,false,"",100,50,"",true,true,true));
        assertThrows(IllegalStateException.class,()->new ApiSecurityFilter(TOKEN,false,false,"",100,50,"",false,true,true));

        // Without the explicit public-demo flag, a configured token still protects remote requests.
        var f=new ApiSecurityFilter(TOKEN,false,false,"",100,50,"",true,false,true);
        var req=request("GET","/api/models");
        req.setRemoteAddr("10.1.2.3");
        var res=new MockHttpServletResponse();
        var chain=new MockFilterChain();
        f.doFilter(req,res,chain);
        assertNull(chain.getRequest());
        assertEquals(401,res.getStatus());

        // Even with auth relaxed and no token configured, remote unauthenticated access requires fixture mode.
        var nonFixture=new ApiSecurityFilter("",false,false,"",100,50,"",true,false,false);
        var remote=request("GET","/api/models");
        remote.setRemoteAddr("10.1.2.3");
        var blocked=new MockHttpServletResponse();
        var blockedChain=new MockFilterChain();
        nonFixture.doFilter(remote,blocked,blockedChain);
        assertNull(blockedChain.getRequest());
        assertEquals(403,blocked.getStatus());
    }

    @Test
    void configuredCredentialsApplyRolesAndAttachAStableOwner() throws Exception{
        String operatorToken="abcdef0123456789abcdef0123456789";
        var f=new ApiSecurityFilter("",true,false,"",100,50,
                "read-only:VIEWER="+TOKEN+";worker:OPERATOR="+operatorToken);
        var viewer=request("GET","/api/models");
        viewer.addHeader("Authorization","Bearer "+TOKEN);
        var viewerChain=new MockFilterChain();
        f.doFilter(viewer,new MockHttpServletResponse(),viewerChain);
        assertEquals("read-only",viewerChain.getRequest().getAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE));
        assertEquals("VIEWER",viewerChain.getRequest().getAttribute(ApiSecurityFilter.ROLE_ATTRIBUTE));

        var denied=request("POST","/api/workflows");
        denied.addHeader("Authorization","Bearer "+TOKEN);
        var deniedResponse=new MockHttpServletResponse();
        f.doFilter(denied,deniedResponse,new MockFilterChain());
        assertEquals(403,deniedResponse.getStatus());

        var allowed=request("POST","/api/workflows");
        allowed.addHeader("Authorization","Bearer "+operatorToken);
        var allowedChain=new MockFilterChain();
        f.doFilter(allowed,new MockHttpServletResponse(),allowedChain);
        assertEquals("worker",allowedChain.getRequest().getAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE));
        assertEquals("OPERATOR",allowedChain.getRequest().getAttribute(ApiSecurityFilter.ROLE_ATTRIBUTE));
    }

    @Test
    void malformedOrDuplicateApiCredentialsFailAtStartup(){
        assertThrows(IllegalStateException.class,()->new ApiSecurityFilter("",true,false,"",100,50,"worker:BAD_ROLE="+"x".repeat(32)));
        assertThrows(IllegalStateException.class,()->new ApiSecurityFilter("",true,false,"",100,50,
                "worker:OPERATOR="+TOKEN+";worker:VIEWER="+"x".repeat(32)));
        assertThrows(IllegalStateException.class,()->new ApiSecurityFilter("",true,false,"",100,50,
                "worker:OPERATOR="+TOKEN+";other:VIEWER="+TOKEN));
    }

    @Test
    void pathVariantsCannotBypassToken() throws Exception{
        var f=filter(TOKEN,true,false,"",100,50);
        for(String uri:new String[]{"/api/workflows","/api;/workflows","//api//workflows","/api/models;x=1","/actuator"}){
            var chain=new MockFilterChain();
            var res=new MockHttpServletResponse();
            f.doFilter(request("GET",uri),res,chain);
            assertNull(chain.getRequest(),"must be blocked: "+uri);
            assertEquals(401,res.getStatus(),"must be blocked: "+uri);
        }
        var healthChain=new MockFilterChain();
        f.doFilter(request("GET","/api/health;v=1"),new MockHttpServletResponse(),healthChain);
        assertNotNull(healthChain.getRequest());
    }

    @Test
    void publicUiAssetsLoadWithoutTokenButApiAndUnknownPathsRemainProtected() throws Exception{
        var f=filter(TOKEN,true,false,"",100,50);
        for(String uri:new String[]{"/","/index.html","/app.js","/styles.css"}){
            var chain=new MockFilterChain();
            var response=new MockHttpServletResponse();
            f.doFilter(request("GET",uri),response,chain);
            assertNotNull(chain.getRequest(),"public UI asset should load: "+uri);
            assertEquals(200,response.getStatus());
        }
        assertEquals(401,status(f,request("GET","/api/models")));
        assertEquals(401,status(f,request("GET","/unknown")));
        assertEquals(401,status(f,request("POST","/")));
    }

    @Test
    void crossOriginRequestsBlockedUnlessSameOriginOrAllowlisted() throws Exception{
        var f=filter("",false,false,"https://console.example, https://other.example:8443/",100,50);
        assertEquals(403,status(f,requestWithOrigin("https://evil.example")));
        assertEquals(403,status(f,requestWithOrigin("null")));
        assertEquals(403,status(f,requestWithOrigin("http://localhost:9999")));
        assertEquals(200,status(f,requestWithOrigin("http://localhost:8091")));
        assertEquals(200,status(f,requestWithOrigin("https://console.example")));
        assertEquals(200,status(f,requestWithOrigin("https://other.example:8443")));
    }

    @Test
    void invalidAllowedOriginFailsFast(){
        assertThrows(IllegalStateException.class,()->filter("",false,false,"not-an-origin",100,50));
    }

    private static MockHttpServletRequest requestWithOrigin(String origin){
        var req=request("GET","/api/models");
        req.addHeader("Origin",origin);
        return req;
    }

    private static int status(ApiSecurityFilter filter,MockHttpServletRequest req) throws Exception{
        var res=new MockHttpServletResponse();
        filter.doFilter(req,res,new MockFilterChain());
        return res.getStatus();
    }

    @Test
    void oversizedDeclaredBodyRejected() throws Exception{
        var req=request("POST","/api/workflows");
        req.setContentType("application/json");
        req.setContent(new byte[ApiSecurityFilter.MAX_BODY_BYTES+1]);
        var res=new MockHttpServletResponse();
        var chain=new MockFilterChain();
        filter("",false,false,"",100,50).doFilter(req,res,chain);
        assertNull(chain.getRequest());
        assertEquals(413,res.getStatus());
        assertTrue(res.getContentAsString().contains("Request too large"));
    }

    @Test
    void oversizedChunkedBodyWithoutContentLengthRejected() throws Exception{
        var req=new ChunkedRequest("POST","/api/workflows",new byte[ApiSecurityFilter.MAX_BODY_BYTES+1]);
        req.setContentType("application/json");
        var res=new MockHttpServletResponse();
        var chain=new MockFilterChain();
        filter("",false,false,"",100,50).doFilter(req,res,chain);
        assertNull(chain.getRequest());
        assertEquals(413,res.getStatus());
    }

    @Test
    void chunkedJsonBodyWithinLimitIsReplayedToChain() throws Exception{
        byte[] json="{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        var req=new ChunkedRequest("POST","/api/workflows",json);
        req.setContentType("application/json; charset=UTF-8");
        var res=new MockHttpServletResponse();
        var chain=new MockFilterChain();
        filter("",false,false,"",100,50).doFilter(req,res,chain);
        assertNotNull(chain.getRequest());
        assertNotSame(req,chain.getRequest());
        assertEquals(new String(json,StandardCharsets.UTF_8),new String(chain.getRequest().getInputStream().readAllBytes(),StandardCharsets.UTF_8));
        assertEquals(json.length,chain.getRequest().getContentLength());
    }

    @Test
    void nonJsonEncodedAndEmptyBodiesHandled() throws Exception{
        var text=request("POST","/api/workflows");
        text.setContentType("text/plain");
        text.setContent("hello".getBytes(StandardCharsets.UTF_8));
        assertEquals(415,status(filter("",false,false,"",100,50),text));

        var encoded=request("POST","/api/workflows");
        encoded.setContentType("application/json");
        encoded.addHeader("Content-Encoding","gzip");
        encoded.setContent("{\"a\":1}".getBytes(StandardCharsets.UTF_8));
        assertEquals(415,status(filter("",false,false,"",100,50),encoded));

        var empty=request("POST","/api/workflows/abc/cancel");
        var chain=new MockFilterChain();
        filter("",false,false,"",100,50).doFilter(empty,new MockHttpServletResponse(),chain);
        assertNotNull(chain.getRequest());
    }

    @Test
    void rateLimitExceededReturns429WithRetryAfter() throws Exception{
        var general=filter("",false,false,"",2,10);
        assertEquals(200,status(general,request("GET","/api/models")));
        assertEquals(200,status(general,request("GET","/api/models")));
        var res=new MockHttpServletResponse();
        var chain=new MockFilterChain();
        general.doFilter(request("GET","/api/models"),res,chain);
        assertNull(chain.getRequest());
        assertEquals(429,res.getStatus());
        assertNotNull(res.getHeader("Retry-After"));
        assertTrue(Long.parseLong(res.getHeader("Retry-After"))>=1);
        assertTrue(res.getContentAsString().contains("Rate limit exceeded"));
        for(int i=0;i<5;i++)assertEquals(200,status(general,request("GET","/api/health")));
        var other=request("GET","/api/models");
        other.setRemoteAddr("127.0.0.2");
        assertEquals(200,status(general,other));

        var mutations=filter("",false,false,"",10,1);
        assertEquals(200,status(mutations,request("POST","/api/workflows/abc/cancel")));
        assertEquals(429,status(mutations,request("POST","/api/workflows/abc/cancel")));
        assertEquals(200,status(mutations,request("GET","/api/models")));
    }

    private static final class ChunkedRequest extends MockHttpServletRequest {
        ChunkedRequest(String method,String uri,byte[] body){
            super(method,uri);
            setScheme("http");
            setServerName("localhost");
            setServerPort(8091);
            addHeader("Host","localhost:8091");
            addHeader("Transfer-Encoding","chunked");
            setRemoteAddr("127.0.0.1");
            setContent(body);
        }
        @Override public long getContentLengthLong(){return -1L;}
        @Override public int getContentLength(){return -1;}
    }
}
