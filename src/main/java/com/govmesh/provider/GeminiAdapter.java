package com.govmesh.provider;
import org.springframework.stereotype.Component;
@Component
public class GeminiAdapter extends CompatibleChatAdapter {
    public GeminiAdapter(ProviderHttpClient http){super(http,"https://generativelanguage.googleapis.com/v1beta/openai/chat/completions","GEMINI_API_KEY");}
    public String provider(){return "Gemini";}
}
