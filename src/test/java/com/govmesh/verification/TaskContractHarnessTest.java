package com.govmesh.verification;

import com.govmesh.enums.TaskContract;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class TaskContractHarnessTest {
    @TempDir Path tempDir;

    @Test
    void referenceSolutionsPassEveryDeterministicAndGeneratedCase() throws Exception {
        var compiler=ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler,"A JDK compiler is required to validate the Java harnesses");
        for(var contract:TaskContract.values()){
            Path dir=Files.createDirectory(tempDir.resolve(contract.name()));
            Path candidate=dir.resolve("Candidate.java");
            Path check=dir.resolve("Check.java");
            Files.writeString(candidate,candidateSource(contract),StandardCharsets.UTF_8);
            Files.writeString(check,contract.harness(),StandardCharsets.UTF_8);
            int result=compiler.run(null,null,null,"-d",dir.toString(),candidate.toString(),check.toString());
            assertEquals(0,result,"Reference candidate and harness must compile for "+contract.name());

            var output=new ByteArrayOutputStream();
            PrintStream original=System.out;
            try(var loader=new URLClassLoader(new java.net.URL[]{dir.toUri().toURL()},null);
                var captured=new PrintStream(output,true,StandardCharsets.UTF_8)){
                System.setOut(captured);
                Class<?> checkClass=Class.forName("Check",true,loader);
                checkClass.getMethod("main",String[].class).invoke(null,(Object)new String[0]);
            }finally{
                System.setOut(original);
            }
            assertEquals("PASS "+contract.expected(),output.toString(StandardCharsets.UTF_8).strip(),contract.name());
        }
    }

    private static String candidateSource(TaskContract contract){
        return switch(contract){
            case JAVA_SECOND_LARGEST -> "import java.util.TreeSet; public class Candidate { public static int secondLargest(int[] a){TreeSet<Integer> values=new TreeSet<>();for(int value:a)values.add(value);if(values.size()<2)throw new IllegalArgumentException();values.pollLast();return values.last();} }";
            case JAVA_PALINDROME -> "public class Candidate { public static boolean isPalindrome(String s){if(s==null)throw new IllegalArgumentException();for(int left=0,right=s.length()-1;left<right;left++,right--)if(s.charAt(left)!=s.charAt(right))return false;return true;} }";
            case JAVA_ARRAY_SUM -> "public class Candidate { public static long sum(int[] a){if(a==null)throw new IllegalArgumentException();long total=0;for(int value:a)total+=value;return total;} }";
            case JAVA_BALANCED_DELIMITERS -> "public class Candidate { public static boolean hasBalancedDelimiters(String s){if(s==null)throw new IllegalArgumentException();char[] stack=new char[s.length()];int size=0;for(int i=0;i<s.length();i++){char c=s.charAt(i);if(c=='('||c=='['||c=='{')stack[size++]=c;else if(c==')'||c==']'||c=='}'){if(size==0)return false;char open=stack[--size];if((c==')'&&open!='(')||(c==']'&&open!='[')||(c=='}'&&open!='{'))return false;}}return size==0;} }";
            case JAVA_ROTATE_RIGHT -> "public class Candidate { public static int[] rotateRight(int[] a,int k){if(a==null||k<0)throw new IllegalArgumentException();int[] result=new int[a.length];if(a.length==0)return result;int shift=k%a.length;for(int i=0;i<a.length;i++)result[(i+shift)%a.length]=a[i];return result;} }";
            case JAVA_RUN_LENGTH_ENCODE -> "public class Candidate { public static String encodeRuns(String s){if(s==null)throw new IllegalArgumentException();StringBuilder result=new StringBuilder();for(int i=0;i<s.length();){char c=s.charAt(i);int end=i+1;while(end<s.length()&&s.charAt(end)==c)end++;result.append(c).append(end-i);i=end;}return result.toString();} }";
        };
    }
}
