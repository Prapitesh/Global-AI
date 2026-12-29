package com.govmesh.exception;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Maps every error to a small, sanitized JSON envelope. Bodies are written directly to the
 * response so content negotiation (for example an SSE Accept header on an unknown workflow,
 * or an unsupported Accept type) can never turn an error into an empty 406 or a 500.
 * Internals are logged server-side only.
 */
@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log=LoggerFactory.getLogger(ApiExceptionHandler.class);
    private final ObjectMapper json;

    public ApiExceptionHandler(ObjectMapper json){this.json=json;}

    @ExceptionHandler(IllegalArgumentException.class)
    public void bad(IllegalArgumentException e,HttpServletResponse res) throws IOException {
        String message=e.getMessage()==null?"Invalid request":e.getMessage();
        write(res,400,Map.of("error",message));
    }
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public void invalid(MethodArgumentNotValidException e,HttpServletResponse res) throws IOException {
        var errors=new LinkedHashMap<String,String>();
        e.getBindingResult().getFieldErrors().forEach(f->errors.put(f.getField(),f.getDefaultMessage()));
        var body=new LinkedHashMap<String,Object>();
        body.put("error","Invalid request");
        body.put("fields",errors);
        write(res,400,body);
    }
    @ExceptionHandler(NoSuchElementException.class)
    public void missing(HttpServletResponse res) throws IOException {
        write(res,404,Map.of("error","Resource not found"));
    }
    @ExceptionHandler(IllegalStateException.class)
    public void busy(IllegalStateException e,HttpServletResponse res) throws IOException {
        write(res,429,Map.of("error",e.getMessage()==null?"Service busy":e.getMessage()));
    }
    @ExceptionHandler(IdempotencyConflictException.class)
    public void conflict(IdempotencyConflictException e,HttpServletResponse res) throws IOException {
        write(res,409,Map.of("error",e.getMessage()==null?"Idempotency conflict":e.getMessage()));
    }
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public void unreadable(HttpServletResponse res) throws IOException {
        write(res,400,Map.of("error","Malformed request body"));
    }
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public void mediaType(HttpServletResponse res) throws IOException {
        write(res,415,Map.of("error","Content-Type must be application/json"));
    }
    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    public void notAcceptable(HttpServletResponse res) throws IOException {
        write(res,406,Map.of("error","Not acceptable"));
    }
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public void method(HttpServletResponse res) throws IOException {
        write(res,405,Map.of("error","Method not allowed"));
    }
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public void mismatch(HttpServletResponse res) throws IOException {
        write(res,400,Map.of("error","Invalid parameter"));
    }
    @ExceptionHandler({ServletRequestBindingException.class,HandlerMethodValidationException.class})
    public void binding(HttpServletResponse res) throws IOException {
        write(res,400,Map.of("error","Missing required request header or parameter"));
    }
    @ExceptionHandler(NoResourceFoundException.class)
    public void noResource(HttpServletResponse res) throws IOException {
        write(res,404,Map.of("error","Not found"));
    }
    @ExceptionHandler(NoHandlerFoundException.class)
    public void noHandler(HttpServletResponse res) throws IOException {
        write(res,404,Map.of("error","Not found"));
    }
    @ExceptionHandler(ErrorResponseException.class)
    public void frameworkError(ErrorResponseException e,HttpServletResponse res) throws IOException {
        int status=e.getStatusCode().value();
        String message=switch(status){
            case 400->"Bad request";
            case 404->"Not found";
            case 405->"Method not allowed";
            case 406->"Not acceptable";
            case 415->"Unsupported media type";
            default->status>=500?"Internal server error":"Request failed";
        };
        write(res,status,Map.of("error",message));
    }
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public void clientDisconnected() {
        // Client closed an async/SSE connection; nothing to send.
    }
    @ExceptionHandler(Exception.class)
    public void unexpected(Exception e,HttpServletRequest request,HttpServletResponse response) throws IOException {
        if(response.isCommitted()){
            log.debug("Unhandled {} after response committed on {} {}",e.getClass().getSimpleName(),request.getMethod(),request.getRequestURI());
            return;
        }
        log.error("Unhandled {} on {} {}",e.getClass().getSimpleName(),request.getMethod(),request.getRequestURI());
        write(response,500,Map.of("error","Internal server error"));
    }

    private void write(HttpServletResponse res,int status,Map<String,?> body) throws IOException {
        if(res.isCommitted())return;
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        res.getWriter().write(json.writeValueAsString(body));
    }
}
