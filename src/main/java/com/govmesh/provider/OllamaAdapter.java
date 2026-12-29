package com.govmesh.provider;
import org.springframework.stereotype.Component;
import java.util.*;
@Component
public class OllamaAdapter implements ProviderAdapter {
    private final ProviderHttpClient http;
    public OllamaAdapter(ProviderHttpClient http){this.http=http;}
    public String provider(){return "Ollama";}
    public Set<String> installed(){
        try{Set<String> names=new HashSet<>();for(var m:http.get("http://127.0.0.1:11434/api/tags",2000).path("models"))names.add(m.path("name").asText());return names;}
        catch(Exception e){return Set.of();}
    }
    public ModelGateway.Reply generate(String model,String system,String prompt,int cap,int timeout) throws Exception {
        long start=System.nanoTime();
        var n=http.post("http://127.0.0.1:11434/api/chat",null,Map.of("model",model,"stream",false,"keep_alive",0,"messages",ProviderHttpClient.messages(system,prompt),"options",Map.of("num_predict",cap,"num_ctx",2048,"temperature",0.1)),timeout);
        Integer input=ProviderHttpClient.usageCount(n,"prompt_eval_count");
        Integer output=ProviderHttpClient.usageCount(n,"eval_count");
        return ProviderHttpClient.reply(n.path("message").path("content").asText(),input,output,null,start);
    }
}
