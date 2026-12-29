package com.govmesh.service;
import com.govmesh.enums.WorkflowStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import jakarta.annotation.PreDestroy;
import java.util.EnumSet;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
@Service
public class WorkflowEventService {
    private static final EnumSet<WorkflowStatus> TERMINAL=EnumSet.of(WorkflowStatus.COMPLETED,WorkflowStatus.FAILED,WorkflowStatus.PARTIAL,WorkflowStatus.CANCELLED,WorkflowStatus.INTERRUPTED);
    private final WorkflowPersistenceService persistence;
    private final ExecutorService executor=Executors.newFixedThreadPool(8);
    private final Semaphore slots=new Semaphore(8);
    public WorkflowEventService(WorkflowPersistenceService persistence){this.persistence=persistence;}
    @PreDestroy void close(){executor.shutdownNow();}
    public SseEmitter stream(String id,long cursor){
        persistence.status(id,false);
        if(cursor<0)throw new IllegalArgumentException("Invalid event cursor");
        if(!slots.tryAcquire())throw new IllegalStateException("SSE capacity exceeded");
        var emitter=new SseEmitter(180000L);
        var done=new AtomicBoolean();
        emitter.onCompletion(()->done.set(true));
        emitter.onTimeout(()->{done.set(true);emitter.complete();});
        emitter.onError(error->done.set(true));
        try{executor.submit(()->{
            long last=cursor;long heartbeat=System.currentTimeMillis();
            try{
                while(!done.get()){
                    var events=persistence.eventsAfter(id,last);
                    for(var event:events){emitter.send(SseEmitter.event().id(Long.toString(event.id())).name("trace").data(event));last=event.id();}
                    // Status may become terminal after the first event query; drain again before closing.
                    var status=persistence.status(id,false).status();
                    if(TERMINAL.contains(status)&&persistence.eventsAfter(id,last).isEmpty()){
                        emitter.send(SseEmitter.event().name("terminal").data(status.name()));emitter.complete();break;
                    }
                    if(System.currentTimeMillis()-heartbeat>10000){emitter.send(SseEmitter.event().comment("keepalive"));heartbeat=System.currentTimeMillis();}
                    Thread.sleep(250);
                }
            }catch(Exception error){emitter.completeWithError(error);}
            finally{slots.release();}
        });}catch(RejectedExecutionException error){slots.release();emitter.completeWithError(error);}
        return emitter;
    }
}
