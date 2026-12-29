package com.govmesh.service;

import com.govmesh.enums.VerificationOutcome;
import com.govmesh.verification.Verifier;
import org.springframework.stereotype.Service;

@Service
public class RecoveryPolicy {
    public boolean retryVerifier(Verifier.Result result,int remainingMillis){
        return VerificationOutcome.VERIFIER_ERROR.name().equals(result.outcome())&&remainingMillis>1000;
    }
    public String providerFeedback(){return "Previous provider failed.";}
    public String verificationFeedback(Verifier.Result result){
        String evidence=result.evidence();
        return "Fix previous failure: "+evidence.substring(0,Math.min(300,evidence.length()));
    }
}
