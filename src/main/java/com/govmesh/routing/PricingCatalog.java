package com.govmesh.routing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;

@Component
public class PricingCatalog {
    private static final BigDecimal TOKENS_PER_MILLION=new BigDecimal("1000000");
    private final Map<String,Rate> rates;
    private final LocalDate asOf;

    public record Rate(BigDecimal inputUsdPerMillion,BigDecimal outputUsdPerMillion){}
    public record Estimate(BigDecimal usd,LocalDate asOf){}

    public PricingCatalog(@Value("${govmesh.pricing.as-of:}") String asOf,
                          @Value("${govmesh.pricing.rates:}") String configuredRates){
        this.rates=parseRates(configuredRates);
        if(this.rates.isEmpty()){
            this.asOf=null;
        }else{
            try{
                this.asOf=LocalDate.parse(asOf);
            }catch(DateTimeParseException|NullPointerException error){
                throw new IllegalStateException("Set GOVMESH_PRICING_AS_OF to an ISO date when model prices are configured");
            }
        }
    }

    public Estimate estimate(String modelId,Integer inputTokens,Integer outputTokens){
        Rate rate=rates.get(modelId);
        if(rate==null||inputTokens==null||outputTokens==null||inputTokens<0||outputTokens<0)return null;
        BigDecimal input=rate.inputUsdPerMillion().multiply(BigDecimal.valueOf(inputTokens));
        BigDecimal output=rate.outputUsdPerMillion().multiply(BigDecimal.valueOf(outputTokens));
        return new Estimate(input.add(output).divide(TOKENS_PER_MILLION,10,RoundingMode.HALF_UP),asOf);
    }

    public boolean hasRate(String modelId){return rates.containsKey(modelId);}

    private static Map<String,Rate> parseRates(String raw){
        Map<String,Rate> result=new HashMap<>();
        if(raw==null||raw.isBlank())return Map.of();
        for(String item:raw.split(";")){
            String[] entry=item.trim().split("=",2);
            if(entry.length!=2||!entry[0].matches("[a-z][a-z0-9-]{0,39}"))throw new IllegalStateException("Invalid GOVMESH_MODEL_PRICING entry");
            String[] amounts=entry[1].split("/",-1);
            if(amounts.length!=2)throw new IllegalStateException("Model prices must be input/output USD per million tokens");
            try{
                BigDecimal input=new BigDecimal(amounts[0]);
                BigDecimal output=new BigDecimal(amounts[1]);
                if(input.signum()<0||output.signum()<0)throw new IllegalStateException("Model token rates cannot be negative");
                if(result.putIfAbsent(entry[0],new Rate(input,output))!=null)throw new IllegalStateException("Duplicate model price entry");
            }catch(NumberFormatException error){
                throw new IllegalStateException("Invalid model token price",error);
            }
        }
        return Map.copyOf(result);
    }
}
