package com.govmesh.provider;
import org.springframework.stereotype.Component;
@Component
public class FixtureAdapter {
    public ModelGateway.Reply plan(String prompt,int cap) throws Exception {
        if(prompt.contains("FIXTURE_PLAN_ERROR"))throw new IllegalStateException("SIMULATED planner provider failure");
        return new ModelGateway.Reply("SIMULATED_PLAN: 1) restate contract edge cases; 2) implement the smallest correct solution; 3) let the independent verifier decide.",Math.min(cap,80),1);
    }

    public ModelGateway.Reply review(String prompt,int cap) throws Exception {
        if(prompt.contains("FIXTURE_REVIEW_ERROR"))throw new IllegalStateException("SIMULATED reviewer provider failure");
        return new ModelGateway.Reply("SIMULATED_REVIEW: Recheck duplicate values, negative inputs, and the required exception case against the independent harness.",Math.min(cap,100),1);
    }

    public ModelGateway.Reply generate(String prompt,int cap,int timeout,int attempt) throws Exception {
        if(prompt.contains("FIXTURE_PROVIDER_FIRST")&&attempt==1)throw new IllegalStateException("SIMULATED provider failure");
        if(prompt.contains("FIXTURE_CANCEL"))Thread.sleep(Math.min(timeout,3500));
        String code=prompt.contains("FIXTURE_VERIFIER_ERROR")?"FIXTURE_VERIFIER_ERROR":prompt.contains("FIXTURE_UNKNOWN")?"FIXTURE_UNKNOWN":prompt.contains("FAULT_ALWAYS")||(prompt.contains("FAULT_FIRST")&&attempt==1)?"FIXTURE_INVALID":"FIXTURE_VALID";
        return new ModelGateway.Reply(code,Math.min(cap,100),1);
    }
}
