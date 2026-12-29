package com.govmesh.verification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DockerVerifierIntegrationTest {
    @Test
    @EnabledIfEnvironmentVariable(named="GOVMESH_DOCKER_TESTS",matches="true")
    void isolatedVerifierAcceptsReferenceAndRejectsIncorrectCandidate(){
        var verifier=new Verifier();
        verifier.fixture=false;
        verifier.docker=true;
        verifier.dockerCommand="docker";

        String valid="public class Candidate { public static long sum(int[] a){if(a==null)throw new IllegalArgumentException();long total=0;for(int value:a)total+=value;return total;} }";
        String invalid="public class Candidate { public static long sum(int[] a){return 0;} }";

        assertEquals("PASS",verifier.verify("JAVA_ARRAY_SUM",valid,20000).outcome());
        assertEquals("FAIL",verifier.verify("JAVA_ARRAY_SUM",invalid,20000).outcome());
    }
}
