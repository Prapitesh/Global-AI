package com.govmesh.verification;
import com.govmesh.enums.TaskContract;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Component
public class Verifier {
 public record Result(String outcome,String evidence){}
 static final int MAX_SOURCE_CHARS=24000;
 static final int MAX_LOG_BYTES=16384;
 private static final Pattern FENCED=Pattern.compile("(?is)^\\s*```(?:java)?\\s*(.*?)```");
 private static final Pattern FORBIDDEN=Pattern.compile("\\b(System|Runtime|ProcessBuilder|ClassLoader|Check|Thread|ThreadGroup|Class|Unsafe|MethodHandles|MethodHandle|ScriptEngine|Socket|ServerSocket|URL|URI|Files|Paths|RandomAccessFile|FileInputStream|FileOutputStream|FileReader|FileWriter|PrintWriter|ObjectInputStream|ObjectOutputStream|native)\\b|java\\.lang\\.reflect|javax\\.script|java\\.nio\\.file|jdk\\.internal|sun\\.misc");
 @Value("${govmesh.fixture}") boolean fixture;
 @Value("${govmesh.docker}") boolean docker;
 @Value("${govmesh.docker-command:docker}") String dockerCommand="docker";

 static String normalizeSource(String code){
     var fenced=FENCED.matcher(code);String source=code.strip();
     if(fenced.find())source=fenced.group(1).strip();
     return source;
 }

 static String sourceRejection(String source){
     if(source.length()>MAX_SOURCE_CHARS)return "Candidate source exceeds limit";
     if(FORBIDDEN.matcher(source).find())return "Forbidden reference in narrow Java contract";
     return null;
 }

 public Result verify(String taskType,String code,int timeout){
 TaskContract contract=TaskContract.valueOf(taskType);
 if(fixture)return switch(code){
 case "FIXTURE_VALID" -> new Result("PASS","SIMULATED fixture outcome (not actual code execution)");
 case "FIXTURE_VERIFIER_ERROR" -> new Result("VERIFIER_ERROR","SIMULATED verifier outage");
 case "FIXTURE_UNKNOWN" -> new Result("UNKNOWN","SIMULATED evidence unavailable");
 default -> new Result("FAIL","SIMULATED invalid candidate");
 };
 if(timeout<1000)return new Result("UNKNOWN","Insufficient time for isolated verification");
 if(!docker)return new Result("UNKNOWN","Docker isolation not enabled; generated source was not executed");
 String source=normalizeSource(code);
 String rejection=sourceRejection(source);
 if(rejection!=null)return new Result("FAIL",rejection);
 Path dir=null; Process p=null;String container="govmesh-"+UUID.randomUUID();
 try{
 dir=Files.createTempDirectory("govmesh-");
 Files.writeString(dir.resolve("Candidate.java"),source);
 Files.writeString(dir.resolve("Check.java"),contract.harness());
 Path out=dir.resolve("result.log");
 p=new ProcessBuilder(dockerCommand,"run","--rm","--name",container,"--pull","never","--network","none","--log-driver","none","--read-only","--cap-drop","ALL","--security-opt","no-new-privileges","--pids-limit","64","--memory","256m","--cpus","1","--user","10001:10001","--ulimit","nofile=256:256","--tmpfs","/tmp:rw,noexec,nosuid,nodev,size=32m","--mount","type=bind,source="+dir.toAbsolutePath()+",target=/src,readonly","eclipse-temurin:21-jdk","sh","-c","javac -proc:none -d /tmp /src/Candidate.java /src/Check.java && java -cp /tmp Check").redirectErrorStream(true).redirectOutput(out.toFile()).start();
 long end=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(Math.min(timeout,20000));
 while(p.isAlive()&&System.nanoTime()<end&&Files.size(out)<=MAX_LOG_BYTES)p.waitFor(100,TimeUnit.MILLISECONDS);
 if(p.isAlive()){p.destroyForcibly();new ProcessBuilder(dockerCommand,"rm","-f",container).start().waitFor(5,TimeUnit.SECONDS);return new Result("VERIFIER_ERROR","Isolated runner timeout or output limit");}
 if(Files.size(out)>MAX_LOG_BYTES)return new Result("VERIFIER_ERROR","Isolated runner output limit");
 String log;try(var in=Files.newInputStream(out)){log=new String(in.readNBytes(2000),StandardCharsets.UTF_8);}
 if(p.exitValue()==125||p.exitValue()==126||p.exitValue()==127)return new Result("VERIFIER_ERROR","Container unavailable");
 return p.exitValue()==0&&log.strip().equals("PASS "+contract.expected())?new Result("PASS","Independent test harness passed "+contract.expected()):new Result("FAIL",log);
 }catch(Exception e){return new Result("VERIFIER_ERROR","Isolated runner unavailable or interrupted");}finally{if(p!=null&&p.isAlive())p.destroyForcibly();if(dir!=null)try(var stream=Files.walk(dir)){stream.sorted(Comparator.reverseOrder()).forEach(x->{try{Files.deleteIfExists(x);}catch(Exception ignored){}});}catch(Exception ignored){}}
 }
}
