package com.govmesh.provider;
import org.springframework.stereotype.Component;
@Component
public class OpenAiAdapter extends CompatibleChatAdapter {
    public OpenAiAdapter(ProviderHttpClient http){super(http,"https://api.openai.com/v1/chat/completions","OPENAI_API_KEY");}
    public String provider(){return "OpenAI";}
}
