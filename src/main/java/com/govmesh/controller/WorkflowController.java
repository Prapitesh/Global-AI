package com.govmesh.controller;
import com.govmesh.dto.*;
import com.govmesh.model.WorkflowData.*;
import com.govmesh.provider.ModelGateway;
import com.govmesh.service.WorkflowService;
import com.govmesh.service.WorkflowEventService;
import com.govmesh.service.DiagnosticsService;
import com.govmesh.security.ApiSecurityFilter;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.*;
@RestController
@RequestMapping("/api")
public class WorkflowController {
 private final WorkflowService service;
 private final WorkflowEventService eventService;
 private final DiagnosticsService diagnostics;
 public WorkflowController(WorkflowService service,WorkflowEventService eventService,DiagnosticsService diagnostics){this.service=service;this.eventService=eventService;this.diagnostics=diagnostics;}
 @GetMapping("/health") public StatusResponse health(){return new StatusResponse("UP");}
 @GetMapping("/health/ready") public ResponseEntity<ReadinessResponse> readiness(){
     try{
         var readiness=service.readiness();
         boolean ready=readiness.workerEnabled();
         var depth=readiness.queueDepth();
         var result=new ReadinessResponse(ready?"READY":"NOT_READY","UP",depth.pending(),depth.active(),depth.capacity(),readiness.workerEnabled());
         return ready?ResponseEntity.ok(result):ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(result);
     }catch(DataAccessException error){
         return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                 .body(new ReadinessResponse("NOT_READY","DOWN",null,null,8,false));
     }
 }
 @GetMapping("/diagnostics") public DiagnosticsResponse diagnostics(){return diagnostics.get();}
 @GetMapping("/models") public List<ModelGateway.Model> models(){return service.models();}
 @GetMapping("/models/profiles") public List<ModelProfileView> profiles(){
     return service.profiles().stream().map(ModelProfileView::from).toList();
 }
 @GetMapping("/benchmarks") public List<Benchmark> benchmarks(@RequestAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE) String owner,
         @RequestAttribute(ApiSecurityFilter.ROLE_ATTRIBUTE) String role){return service.benchmarks(owner,"ADMIN".equals(role));}
 @PostMapping("/workflows") public ResponseEntity<WorkflowAccepted> create(@Valid @RequestBody TaskRequest request,@RequestHeader(value="Idempotency-Key",required=false) String key,
         @RequestAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE) String owner){return ResponseEntity.accepted().body(new WorkflowAccepted(service.submit(request,key,owner)));}
 @GetMapping("/workflows/{id}") public WorkflowResponse get(@PathVariable String id,@RequestAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE) String owner,
         @RequestAttribute(ApiSecurityFilter.ROLE_ATTRIBUTE) String role){return service.status(id,owner,"ADMIN".equals(role));}
 @GetMapping("/workflows/{id}/trace") public List<Event> trace(@PathVariable String id,@RequestAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE) String owner,
         @RequestAttribute(ApiSecurityFilter.ROLE_ATTRIBUTE) String role){service.status(id,owner,"ADMIN".equals(role));return service.events(id);}
 @GetMapping(value="/workflows/{id}/events",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
 public SseEmitter events(@PathVariable String id,@RequestHeader(value="Last-Event-ID",required=false,defaultValue="0") long cursor,
         @RequestAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE) String owner,@RequestAttribute(ApiSecurityFilter.ROLE_ATTRIBUTE) String role){
     service.status(id,owner,"ADMIN".equals(role));
     return eventService.stream(id,cursor);
 }
 @PostMapping("/workflows/{id}/cancel") public StatusResponse cancel(@PathVariable String id,@RequestAttribute(ApiSecurityFilter.PRINCIPAL_ATTRIBUTE) String owner,
         @RequestAttribute(ApiSecurityFilter.ROLE_ATTRIBUTE) String role){service.cancel(id,owner,"ADMIN".equals(role));return new StatusResponse("CANCEL_REQUESTED");}
}
