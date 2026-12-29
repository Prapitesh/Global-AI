package com.govmesh.service;

import com.govmesh.verification.Verifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RecoveryPolicyTest {
    private final RecoveryPolicy policy=new RecoveryPolicy();

    @Test
    void verifierIsRetriedOnlyForVerifierErrorsWithEnoughTimeLeft(){
        assertTrue(policy.retryVerifier(new Verifier.Result("VERIFIER_ERROR","container unavailable"),1001));
        assertFalse(policy.retryVerifier(new Verifier.Result("VERIFIER_ERROR","container unavailable"),1000));
        assertFalse(policy.retryVerifier(new Verifier.Result("VERIFIER_ERROR","container unavailable"),0));
        assertFalse(policy.retryVerifier(new Verifier.Result("FAIL","AssertionError"),5000));
        assertFalse(policy.retryVerifier(new Verifier.Result("UNKNOWN","not executed"),5000));
        assertFalse(policy.retryVerifier(new Verifier.Result("PASS","ok"),5000));
    }

    @Test
    void verificationFeedbackIsBoundedToDiagnosticPrefix(){
        String feedback=policy.verificationFeedback(new Verifier.Result("FAIL","e".repeat(1000)));
        assertTrue(feedback.startsWith("Fix previous failure: "));
        assertEquals("Fix previous failure: ".length()+300,feedback.length());
        assertEquals("Fix previous failure: short",policy.verificationFeedback(new Verifier.Result("FAIL","short")));
        assertEquals("Previous provider failed.",policy.providerFeedback());
    }
}
