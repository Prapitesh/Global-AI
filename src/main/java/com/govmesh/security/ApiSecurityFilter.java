package com.govmesh.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * Default-deny request guard: bearer token (production), loopback + Host pinning (local),
 * Origin allowlist, bounded request bodies and per-client rate limits. Never logs credentials.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiSecurityFilter extends OncePerRequestFilter {
    static final int MAX_BODY_BYTES=16*1024;
    public static final String PRINCIPAL_ATTRIBUTE="govmesh.authenticatedPrincipal";
    public static final String ROLE_ATTRIBUTE="govmesh.authenticatedRole";
    private static final Set<String> HEALTH_PATHS=Set.of("/api/health","/api/health/ready");
    private static final Set<String> PUBLIC_ASSET_PATHS=Set.of("/","/index.html","/app.js","/styles.css");
    private static final String CSP="default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";
    private static final Logger audit=LoggerFactory.getLogger("com.govmesh.security.audit");

    private final Map<String,Credential> credentials;
    private final boolean authenticationRequired;
    private final boolean hsts;
    private final Set<String> allowedOrigins;
    private final RateLimiter rateLimiter;

    private final boolean allowUnauthenticatedRemote;

    @Autowired public ApiSecurityFilter(
            @Value("${govmesh.api-token:}") String token,
            @Value("${govmesh.require-auth:false}") boolean requireAuth,
            @Value("${govmesh.hsts-enabled:false}") boolean hsts,
            @Value("${govmesh.allowed-origins:}") String allowedOrigins,
            @Value("${govmesh.rate-limit.requests-per-minute:240}") int requestsPerMinute,
            @Value("${govmesh.rate-limit.mutations-per-minute:60}") int mutationsPerMinute,
            @Value("${govmesh.api-credentials:}") String configuredCredentials,
            @Value("${govmesh.allow-unauthenticated-remote:false}") boolean allowUnauthenticatedRemote,
            @Value("${govmesh.public-demo:false}") boolean publicDemoRequested,
            @Value("${govmesh.fixture:false}") boolean fixture){
        Map<String,Credential> configured=parseCredentials(configuredCredentials);
        if(token!=null&&!token.isBlank()){
            if(token.length()<32)throw new IllegalStateException("Configure GOVMESH_API_TOKEN with at least 32 characters");
            if(configured.containsKey("legacy"))throw new IllegalStateException("Credential subject 'legacy' is reserved");
            configured.put("legacy",new Credential("legacy",Role.ADMIN,sha256(token)));
        }
        if(requireAuth&&configured.isEmpty())throw new IllegalStateException("Configure GOVMESH_API_TOKEN or GOVMESH_API_CREDENTIALS");
        // Public fixture demo: only honored with fixture=true, allow-unauthenticated-remote=true and require-auth=false.
        // It intentionally ignores token/credential env vars so a fixture-only public demo can be tokenless.
        if(publicDemoRequested&&!(fixture&&allowUnauthenticatedRemote&&!requireAuth)){
            throw new IllegalStateException("govmesh.public-demo requires fixture mode, allow-unauthenticated-remote=true, and require-auth=false");
        }
        boolean demoPublic = allowUnauthenticatedRemote && !requireAuth && (configured.isEmpty() || (publicDemoRequested && fixture));
        if(demoPublic)configured=Map.of();
        this.credentials=Map.copyOf(configured);
        this.authenticationRequired = !demoPublic && (requireAuth || !configured.isEmpty());
        this.allowUnauthenticatedRemote = demoPublic;
        this.hsts=hsts;
        this.allowedOrigins=parseOrigins(allowedOrigins);
        this.rateLimiter=new RateLimiter(requestsPerMinute,mutationsPerMinute);
    }

    ApiSecurityFilter(String token,boolean requireAuth,boolean hsts,String allowedOrigins,
                      int requestsPerMinute,int mutationsPerMinute){
        this(token,requireAuth,hsts,allowedOrigins,requestsPerMinute,mutationsPerMinute,"",false);
    }

    ApiSecurityFilter(String token,boolean requireAuth,boolean hsts,String allowedOrigins,
                      int requestsPerMinute,int mutationsPerMinute,String configuredCredentials){
        this(token,requireAuth,hsts,allowedOrigins,requestsPerMinute,mutationsPerMinute,configuredCredentials,false);
    }

    ApiSecurityFilter(String token,boolean requireAuth,boolean hsts,String allowedOrigins,
                      int requestsPerMinute,int mutationsPerMinute,String configuredCredentials,
                      boolean allowUnauthenticatedRemote){
        this(token,requireAuth,hsts,allowedOrigins,requestsPerMinute,mutationsPerMinute,configuredCredentials,
                allowUnauthenticatedRemote,false,false);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain) throws ServletException,IOException{
        applySecurityHeaders(res);
        String path=canonicalPath(req);
        boolean health=HEALTH_PATHS.contains(path);
        boolean publicAsset=isPublicAsset(path,req.getMethod());

        if(!authenticationRequired&&!allowUnauthenticatedRemote&&!isLoopback(req.getRemoteAddr())){
            reject(req,res,403,"Remote access requires bearer token authentication");return;
        }
        if(!authenticationRequired&&!allowUnauthenticatedRemote&&!isLoopbackHost(hostOf(req))){
            reject(req,res,403,"Non-loopback Host requires bearer token authentication");return;
        }
        Credential principal=null;
        if(!health&&!publicAsset&&authenticationRequired){
            principal=authenticate(req.getHeader("Authorization"));
            if(principal==null){
                res.setHeader("WWW-Authenticate","Bearer");
                reject(req,res,401,"Unauthorized");return;
            }
            if(isMutation(req.getMethod())&&principal.role()==Role.VIEWER){
                reject(req,res,403,"Insufficient role");return;
            }
        }else if(!health&&!publicAsset){
            principal=new Credential("legacy",Role.ADMIN,null);
        }
        if(principal!=null){
            req.setAttribute(PRINCIPAL_ATTRIBUTE,principal.subject());
            req.setAttribute(ROLE_ATTRIBUTE,principal.role().name());
            if(isMutation(req.getMethod()))audit.info("SECURITY_AUDIT result=authorized subject={} role={} method={} path={}",
                    principal.subject(),principal.role(),req.getMethod(),safePath(req.getRequestURI()));
        }
        if(!originAllowed(req)){
            reject(req,res,403,"Cross-origin request blocked");return;
        }
        if(!health&&!publicAsset){
            boolean mutation=isMutation(req.getMethod());
            var decision=rateLimiter.check(String.valueOf(req.getRemoteAddr()),mutation,System.currentTimeMillis());
            if(!decision.allowed()){
                res.setHeader("Retry-After",Long.toString(decision.retryAfterSeconds()));
                reject(req,res,429,"Rate limit exceeded");return;
            }
        }
        if(isMutation(req.getMethod())){
            HttpServletRequest guarded=guardBody(req,res);
            if(guarded==null)return;
            chain.doFilter(guarded,res);
            return;
        }
        chain.doFilter(req,res);
    }

    /** Reads mutating payloads up to the limit regardless of Content-Length, so chunked or misdeclared bodies cannot bypass it. */
    private HttpServletRequest guardBody(HttpServletRequest req,HttpServletResponse res) throws IOException{
        if(req.getContentLengthLong()>MAX_BODY_BYTES){
            res.setHeader("Connection","close");
            reject(req,res,413,"Request too large");return null;
        }
        String encoding=req.getHeader("Content-Encoding");
        if(encoding!=null&&!encoding.isBlank()&&!encoding.trim().equalsIgnoreCase("identity")){
            reject(req,res,415,"Content encoding not supported");return null;
        }
        if(req.getContentLengthLong()==0&&req.getHeader("Transfer-Encoding")==null)return req;
        byte[] body;
        try{body=req.getInputStream().readNBytes(MAX_BODY_BYTES+1);}
        catch(IOException error){reject(req,res,400,"Unreadable request body");return null;}
        if(body.length>MAX_BODY_BYTES){
            res.setHeader("Connection","close");
            reject(req,res,413,"Request too large");return null;
        }
        if(body.length>0&&!isJson(req.getContentType())){
            reject(req,res,415,"Request body must be application/json");return null;
        }
        return new CachedBodyRequest(req,body);
    }

    private void applySecurityHeaders(HttpServletResponse res){
        res.setHeader("X-Content-Type-Options","nosniff");
        res.setHeader("X-Frame-Options","DENY");
        res.setHeader("Content-Security-Policy",CSP);
        res.setHeader("Referrer-Policy","no-referrer");
        res.setHeader("Permissions-Policy","accelerometer=(), camera=(), geolocation=(), gyroscope=(), magnetometer=(), microphone=(), payment=(), usb=()");
        res.setHeader("Cross-Origin-Resource-Policy","same-origin");
        res.setHeader("Cross-Origin-Opener-Policy","same-origin");
        res.setHeader("Cache-Control","no-store");
        res.setHeader("Pragma","no-cache");
        if(hsts)res.setHeader("Strict-Transport-Security","max-age=31536000; includeSubDomains");
    }

    private Credential authenticate(String header){
        if(header==null||!header.startsWith("Bearer "))return null;
        byte[] presented=sha256(header.substring(7));
        Credential matched=null;
        for(Credential credential:credentials.values()){
            if(MessageDigest.isEqual(credential.digest(),presented))matched=credential;
        }
        return matched;
    }

    private enum Role { VIEWER, OPERATOR, ADMIN }
    private record Credential(String subject,Role role,byte[] digest){}

    private static Map<String,Credential> parseCredentials(String raw){
        Map<String,Credential> result=new HashMap<>();
        Set<String> digests=new HashSet<>();
        if(raw==null||raw.isBlank())return result;
        for(String item:raw.split(";")){
            String[] pair=item.trim().split("=",2);
            String[] identity=pair.length==2?pair[0].split(":",2):new String[0];
            if(identity.length!=2||!identity[0].matches("[A-Za-z0-9._-]{1,64}"))
                throw new IllegalStateException("Invalid GOVMESH_API_CREDENTIALS entry");
            Role role;
            try{role=Role.valueOf(identity[1]);}
            catch(IllegalArgumentException error){throw new IllegalStateException("Unknown API credential role",error);}
            String secret=pair[1];
            if(secret.length()<32)throw new IllegalStateException("Each API credential secret must contain at least 32 characters");
            byte[] digest=sha256(secret);
            String digestHex=HexFormat.of().formatHex(digest);
            if(result.containsKey(identity[0])||!digests.add(digestHex))
                throw new IllegalStateException("Duplicate API credential subject or secret");
            result.put(identity[0],new Credential(identity[0],role,digest));
        }
        return result;
    }

    private boolean originAllowed(HttpServletRequest req){
        String origin=req.getHeader("Origin");
        if(origin==null)return true;
        String normalized=normalizeOrigin(origin);
        if(normalized==null)return false;
        return normalized.equals(requestOrigin(req))||allowedOrigins.contains(normalized);
    }

    private static boolean isMutation(String method){
        return "POST".equals(method)||"PUT".equals(method)||"PATCH".equals(method)||"DELETE".equals(method);
    }

    private static boolean isJson(String contentType){
        if(contentType==null)return false;
        int semi=contentType.indexOf(';');
        String type=(semi<0?contentType:contentType.substring(0,semi)).trim().toLowerCase(Locale.ROOT);
        return "application/json".equals(type)||(type.startsWith("application/")&&type.endsWith("+json"));
    }

    private static boolean isPublicAsset(String path,String method){
        return ("GET".equals(method)||"HEAD".equals(method))&&PUBLIC_ASSET_PATHS.contains(path);
    }

    /** Collapses duplicate slashes and strips matrix parameters so path tricks cannot skip the guard. */
    static String canonicalPath(HttpServletRequest req){
        String uri=req.getRequestURI()==null?"/":req.getRequestURI();
        String context=req.getContextPath();
        if(context!=null&&!context.isEmpty()&&uri.startsWith(context))uri=uri.substring(context.length());
        StringBuilder builder=new StringBuilder();
        for(String part:uri.split("/")){
            int semi=part.indexOf(';');
            builder.append('/').append(semi>=0?part.substring(0,semi):part);
        }
        String path=builder.length()==0?"/":builder.toString().replaceAll("/{2,}","/");
        return path;
    }

    private static String hostOf(HttpServletRequest req){
        String host=req.getHeader("Host");
        return host==null||host.isBlank()?req.getServerName():host;
    }

    static boolean isLoopback(String address){
        if(address==null)return false;
        return address.startsWith("127.")||"::1".equals(address)||"0:0:0:0:0:0:0:1".equals(address)||"::ffff:127.0.0.1".equals(address);
    }

    static boolean isLoopbackHost(String hostHeader){
        if(hostHeader==null||hostHeader.isBlank())return false;
        try{
            String host=URI.create("http://"+hostHeader.trim()).getHost();
            if(host==null)return false;
            host=host.toLowerCase(Locale.ROOT);
            return "localhost".equals(host)||"[::1]".equals(host)||"0:0:0:0:0:0:0:1".equals(host)||host.matches("127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
        }catch(IllegalArgumentException error){return false;}
    }

    private static String requestOrigin(HttpServletRequest req){
        String host=req.getHeader("Host");
        if(host==null||host.isBlank())host=req.getServerName()+":"+req.getServerPort();
        return normalizeOrigin(req.getScheme()+"://"+host);
    }

    static String normalizeOrigin(String value){
        if(value==null||value.isBlank())return null;
        try{
            URI uri=URI.create(value.trim());
            String scheme=uri.getScheme();
            String host=uri.getHost();
            if(scheme==null||host==null||uri.getRawUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null)return null;
            String path=uri.getRawPath();
            if(path!=null&&!path.isEmpty()&&!"/".equals(path))return null;
            scheme=scheme.toLowerCase(Locale.ROOT);
            if(!"http".equals(scheme)&&!"https".equals(scheme))return null;
            int defaultPort="https".equals(scheme)?443:80;
            int port=uri.getPort()==-1?defaultPort:uri.getPort();
            return scheme+"://"+host.toLowerCase(Locale.ROOT)+(port==defaultPort?"":":"+port);
        }catch(IllegalArgumentException error){return null;}
    }

    private static Set<String> parseOrigins(String raw){
        if(raw==null||raw.isBlank())return Set.of();
        Set<String> origins=new HashSet<>();
        for(String part:raw.split(",")){
            String candidate=part.trim();
            if(candidate.isEmpty())continue;
            if(candidate.endsWith("/"))candidate=candidate.substring(0,candidate.length()-1);
            String normalized=normalizeOrigin(candidate);
            if(normalized==null)throw new IllegalStateException("Invalid origin in govmesh.allowed-origins");
            origins.add(normalized);
        }
        return Set.copyOf(origins);
    }

    private static byte[] sha256(String value){
        try{return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));}
        catch(NoSuchAlgorithmException error){throw new IllegalStateException(error);}
    }

    private void reject(HttpServletRequest req,HttpServletResponse res,int status,String reason) throws IOException{
        audit.warn("SECURITY_AUDIT result=denied status={} method={} path={} remote={} reason={}",
                status,req.getMethod(),safePath(req.getRequestURI()),String.valueOf(req.getRemoteAddr()),reason);
        res.setStatus(status);
        res.setContentType("application/json");
        res.setCharacterEncoding("UTF-8");
        res.getWriter().write("{\"error\":\""+reason+"\"}");
    }

    private static String safePath(String path){
        String cleaned=path==null?"":path.replaceAll("[\\r\\n\\t]","_");
        return cleaned.length()>200?cleaned.substring(0,200):cleaned;
    }
}
