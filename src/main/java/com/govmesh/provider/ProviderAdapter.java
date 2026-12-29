package com.govmesh.provider;
public interface ProviderAdapter {
    String provider();
    ModelGateway.Reply generate(String model,String system,String prompt,int cap,int timeout) throws Exception;
}
