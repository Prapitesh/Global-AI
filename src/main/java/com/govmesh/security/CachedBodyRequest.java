package com.govmesh.security;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/** Replays a bounded, already-read request body so the size limit is enforced before controllers parse it. */
final class CachedBodyRequest extends HttpServletRequestWrapper {
    private final byte[] body;

    CachedBodyRequest(HttpServletRequest request,byte[] body){
        super(request);
        this.body=body;
    }

    @Override public ServletInputStream getInputStream(){
        ByteArrayInputStream input=new ByteArrayInputStream(body);
        return new ServletInputStream(){
            @Override public int read(){return input.read();}
            @Override public int read(byte[] b,int off,int len){return input.read(b,off,len);}
            @Override public boolean isFinished(){return input.available()==0;}
            @Override public boolean isReady(){return true;}
            @Override public void setReadListener(ReadListener listener){throw new UnsupportedOperationException("Async body reading is not supported");}
        };
    }

    @Override public BufferedReader getReader() throws IOException{
        String encoding=getCharacterEncoding();
        Charset charset=encoding==null?StandardCharsets.UTF_8:Charset.forName(encoding);
        return new BufferedReader(new InputStreamReader(getInputStream(),charset));
    }

    @Override public int getContentLength(){return body.length;}
    @Override public long getContentLengthLong(){return body.length;}
}
