package com.trackpro.security;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE+20)
public class BoundedRequestFilter extends OncePerRequestFilter {
    private final ObjectMapper json;
    public BoundedRequestFilter(){
        json=new ObjectMapper();json.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(16384).maxNumberLength(64).build());
    }
    @Override protected boolean shouldNotFilter(HttpServletRequest request){
        String path=request.getRequestURI();
        return !(path.startsWith("/api/v1/auth/")||path.equals("/api/v1/webhooks/resend")||path.equals("/api/v1/sms/inbound")||path.startsWith("/api/v1/sms/inbound/"));
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws IOException,ServletException {
        int maximum=request.getRequestURI().startsWith("/api/v1/auth/")?8192:65536;
        if(request.getContentLengthLong()>maximum){reject(response,413,"Request body exceeds limit");return;}
        byte[] body=request.getInputStream().readNBytes(maximum+1);
        if(body.length>maximum){reject(response,413,"Request body exceeds limit");return;}
        String type=Optional.ofNullable(request.getContentType()).orElse("").toLowerCase(Locale.ROOT);
        if(type.contains("json"))try{if(!json.readTree(body).isObject()){reject(response,400,"Request body must be an object");return;}}
        catch(com.fasterxml.jackson.core.JsonProcessingException|NullPointerException malformed){reject(response,400,"Invalid request body");return;}
        try{chain.doFilter(new Buffered(request,body,type.startsWith("application/x-www-form-urlencoded")),response);}
        catch(InvalidForm malformed){reject(response,400,"Invalid form body");}
    }
    private static void reject(HttpServletResponse response,int status,String message)throws IOException{response.setStatus(status);response.setContentType("application/json");response.getWriter().write("{\"message\":\""+message+"\"}");}
    private static class InvalidForm extends RuntimeException{}
    private static class Buffered extends HttpServletRequestWrapper {
        final byte[] body;final Map<String,String[]> parameters;
        Buffered(HttpServletRequest request,byte[] body,boolean form){
            super(request);this.body=body;
            var values=new LinkedHashMap<String,List<String>>();parse(request.getQueryString(),values);if(form)parse(new String(body,StandardCharsets.UTF_8),values);
            var result=new LinkedHashMap<String,String[]>();values.forEach((key,value)->result.put(key,value.toArray(String[]::new)));parameters=Collections.unmodifiableMap(result);
        }
        static void parse(String encoded,Map<String,List<String>> values){
            if(encoded==null||encoded.isBlank())return;
            String[] fields=encoded.split("&",-1);if(fields.length>128)throw new InvalidForm();
            try{for(String field:fields){String[] parts=field.split("=",2);String key=URLDecoder.decode(parts[0],StandardCharsets.UTF_8);String value=parts.length==1?"":URLDecoder.decode(parts[1],StandardCharsets.UTF_8);values.computeIfAbsent(key,unused->new ArrayList<>()).add(value);}}
            catch(IllegalArgumentException malformed){throw new InvalidForm();}
        }
        @Override public String getCharacterEncoding(){return "UTF-8";}
        @Override public int getContentLength(){return body.length;}
        @Override public long getContentLengthLong(){return body.length;}
        @Override public Map<String,String[]> getParameterMap(){return parameters;}
        @Override public String getParameter(String name){var values=parameters.get(name);return values==null?null:values[0];}
        @Override public String[] getParameterValues(String name){return parameters.get(name);}
        @Override public Enumeration<String> getParameterNames(){return Collections.enumeration(parameters.keySet());}
        @Override public BufferedReader getReader(){return new BufferedReader(new InputStreamReader(getInputStream(),StandardCharsets.UTF_8));}
        @Override public ServletInputStream getInputStream(){
            var input=new ByteArrayInputStream(body);
            return new ServletInputStream(){
                @Override public int read(){return input.read();}
                @Override public int read(byte[] bytes,int offset,int count){return input.read(bytes,offset,count);}
                @Override public boolean isFinished(){return input.available()==0;}
                @Override public boolean isReady(){return true;}
                @Override public void setReadListener(ReadListener listener){try{if(!isFinished())listener.onDataAvailable();if(isFinished())listener.onAllDataRead();}catch(IOException failure){listener.onError(failure);}}
            };
        }
    }
}
