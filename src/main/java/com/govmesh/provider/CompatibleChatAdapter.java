package com.govmesh.provider;
import java.util.Map;
abstract class CompatibleChatAdapter implements ProviderAdapter {
    private final ProviderHttpClient http;
    private final String url,keyName;
    CompatibleChatAdapter(ProviderHttpClient http,String url,String keyName){this.http=http;this.url=url;this.keyName=keyName;}
    public boolean configured(){String key=System.getenv(keyName);return key!=null&&!key.isBlank();}
    public ModelGateway.Reply generate(String model,String system,String prompt,int cap,int timeout) throws Exception {
        if(!configured())throw new IllegalStateException("Provider not configured");
        long start=System.nanoTime();
        var n=http.post(url,System.getenv(keyName),Map.of("model",model,"messages",ProviderHttpClient.messages(system,prompt),"max_tokens",cap,"temperature",0.1),timeout);
        var usage=n.path("usage");
        Integer input=ProviderHttpClient.usageCount(usage,"prompt_tokens");
        Integer output=ProviderHttpClient.usageCount(usage,"completion_tokens");
        Integer total=ProviderHttpClient.usageCount(usage,"total_tokens");
        return ProviderHttpClient.reply(n.path("choices").path(0).path("message").path("content").asText(),input,output,total,start);
    }
}
