package com.govmesh.provider;
import com.fasterxml.jackson.databind.*;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
@Component
public class ProviderHttpClient {
    private final ObjectMapper json;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    public ProviderHttpClient(ObjectMapper json){this.json=json;}
    public JsonNode get(String url,int timeout) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMillis(timeout)).GET().build());
    }
    public JsonNode post(String url,String key,Map<String,Object> values,int timeout) throws Exception {
        var b=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMillis(timeout)).header("Content-Type","application/json");
        if(key!=null)b.header("Authorization","Bearer "+key);
        return send(b.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(values))).build());
    }
    static final int MAX_RESPONSE_BYTES=262144;
    private JsonNode send(HttpRequest request) throws Exception {
        var response=client.send(request,HttpResponse.BodyHandlers.ofInputStream());
        try(var body=response.body()){
            if(response.statusCode()/100!=2)throw new IllegalStateException("Provider HTTP "+response.statusCode());
            long declared=response.headers().firstValueAsLong("Content-Length").orElse(-1L);
            if(declared>MAX_RESPONSE_BYTES)throw new IllegalStateException("Provider response too large");
            byte[] bytes=body.readNBytes(MAX_RESPONSE_BYTES+1);
            if(bytes.length>MAX_RESPONSE_BYTES)throw new IllegalStateException("Provider response too large");
            return json.readTree(bytes);
        }
    }
    public static List<Map<String,String>> messages(String system,String prompt){
        return List.of(Map.of("role","system","content",system),Map.of("role","user","content",prompt));
    }
    static Integer usageCount(JsonNode usage,String name){
        JsonNode value=usage.get(name);
        return value!=null&&value.isIntegralNumber()&&value.canConvertToInt()&&value.asInt()>=0?value.asInt():null;
    }
    public static ModelGateway.Reply reply(String code,Integer tokens,long start){
        if(code.isBlank() || (tokens!=null&&tokens<0))throw new IllegalStateException("Invalid provider output");
        return new ModelGateway.Reply(code,tokens,(System.nanoTime()-start)/1000000);
    }
    public static ModelGateway.Reply reply(String code,Integer inputTokens,Integer outputTokens,Integer reportedTotal,long start){
        if(code.isBlank()||invalidCount(inputTokens)||invalidCount(outputTokens)||invalidCount(reportedTotal))
            throw new IllegalStateException("Invalid provider output or usage");
        Integer total=reportedTotal;
        if(total==null&&inputTokens!=null&&outputTokens!=null)total=Math.addExact(inputTokens,outputTokens);
        return new ModelGateway.Reply(code,total,inputTokens,outputTokens,(System.nanoTime()-start)/1000000);
    }
    private static boolean invalidCount(Integer value){return value!=null&&value<0;}
}
