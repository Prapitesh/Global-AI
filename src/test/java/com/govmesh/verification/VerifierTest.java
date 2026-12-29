package com.govmesh.verification;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VerifierTest {
    private final String referenceSolution="import java.util.TreeSet; public class Candidate { public static int secondLargest(int[] a){ TreeSet<Integer> s=new TreeSet<>(); for(int x:a)s.add(x); if(s.size()<2)throw new IllegalArgumentException(); s.pollLast(); return s.last(); } }";

    @Test
    void fixtureOutcomesAreExplicitlySimulated(){
        var verifier=new Verifier();
        verifier.fixture=true;
        assertEquals("PASS",verifier.verify("JAVA_SECOND_LARGEST","FIXTURE_VALID",5000).outcome());
        assertEquals("VERIFIER_ERROR",verifier.verify("JAVA_SECOND_LARGEST","FIXTURE_VERIFIER_ERROR",5000).outcome());
        assertEquals("UNKNOWN",verifier.verify("JAVA_SECOND_LARGEST","FIXTURE_UNKNOWN",5000).outcome());
        assertEquals("FAIL",verifier.verify("JAVA_SECOND_LARGEST","FIXTURE_INVALID",5000).outcome());
        assertTrue(verifier.verify("JAVA_SECOND_LARGEST","FIXTURE_VALID",5000).evidence().contains("SIMULATED"));
    }

    @Test
    void liveWithoutDockerIsUnknownNotModelFailure(){
        var verifier=new Verifier();
        verifier.docker=false;
        var result=verifier.verify("JAVA_SECOND_LARGEST","public class Candidate {}",5000);
        assertEquals("UNKNOWN",result.outcome());
        assertTrue(result.evidence().contains("Docker isolation not enabled"));
    }

    @Test
    void insufficientTimeIsUnknown(){
        var verifier=new Verifier();
        verifier.docker=true;
        assertEquals("UNKNOWN",verifier.verify("JAVA_SECOND_LARGEST","public class Candidate {}",999).outcome());
    }

    @Test
    void dangerousReferencesAreRejectedBeforeDockerRuns(){
        var verifier=new Verifier();
        verifier.docker=true;
        var result=verifier.verify("JAVA_SECOND_LARGEST","public class Candidate { static { System.exit(0); } }",5000);
        assertEquals("FAIL",result.outcome());
        assertEquals("Forbidden reference in narrow Java contract",result.evidence());
    }

    @Test
    void sourcePolicyAllowsPlainContractSolutionAndStripsFences(){
        String normalized=Verifier.normalizeSource("```java\n"+referenceSolution+"\n```");
        assertEquals(referenceSolution,normalized);
        assertNull(Verifier.sourceRejection(normalized));
    }

    @Test
    void sourcePolicyBlocksReflectionThreadsIoAndOversize(){
        assertNotNull(Verifier.sourceRejection("public class Candidate { Class<?> c = getClass(); }"));
        assertNotNull(Verifier.sourceRejection("public class Candidate { java.lang.reflect.Method m; }"));
        assertNotNull(Verifier.sourceRejection("public class Candidate { void f(){ new Thread().start(); } }"));
        assertNotNull(Verifier.sourceRejection("public class Candidate { void f(){ java.nio.file.Files.readString(null); } }"));
        assertNotNull(Verifier.sourceRejection("public class Candidate { native int x(); }"));
        assertEquals("Candidate source exceeds limit",Verifier.sourceRejection("a".repeat(Verifier.MAX_SOURCE_CHARS+1)));
    }
}
