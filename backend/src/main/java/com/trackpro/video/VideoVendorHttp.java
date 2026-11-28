package com.trackpro.video;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.*;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;

/** HTTPS only, exact host allowlist and pinned public IPv4 resolution; redirects are never followed. */
@Component
public class VideoVendorHttp {
    private static final java.util.concurrent.ScheduledExecutorService DEADLINES=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(task->{var thread=new Thread(task,"video-vendor-http-deadlines");thread.setDaemon(true);return thread;});
    public static final long MAX_MEDIA=100L*1024*1024;
    static URI validate(String url,Set<String> hosts){
        try{var uri=URI.create(url);String host=uri.getHost();if(!"https".equalsIgnoreCase(uri.getScheme())||host==null||!hosts.contains(host.toLowerCase(Locale.ROOT))||!hostname(host)||uri.getPort()!=-1&&uri.getPort()!=443||uri.getRawUserInfo()!=null||uri.getRawFragment()!=null||url.length()>8000)throw new IllegalArgumentException();return uri;}catch(RuntimeException invalid){throw new IllegalArgumentException("Vendor URL requires HTTPS on an explicitly allowed host");}
    }
    static boolean hostname(String host){return host!=null&&host.length()<=253&&host.matches("(?i)(?=.{1,253}$)[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?")&&host.contains(".")&&!host.matches("[0-9.]+")&&!host.endsWith(".")&&!host.contains("..");}
    static boolean publicAddress(InetAddress address){if(!(address instanceof Inet4Address)||address.isAnyLocalAddress()||address.isLoopbackAddress()||address.isLinkLocalAddress()||address.isSiteLocalAddress()||address.isMulticastAddress())return false;byte[] b=address.getAddress();int a=b[0]&255,c=b[1]&255,d=b[2]&255;return a!=0&&a!=127&&a<224&&!(a==100&&c>=64&&c<=127)&&!(a==169&&c==254)&&!(a==192&&c==0)&&!(a==192&&c==0&&d==2)&&!(a==198&&(c==18||c==19||c==51&&d==100))&&!(a==203&&c==0&&d==113);}
    static InetAddress[] approved(String host)throws UnknownHostException{var all=InetAddress.getAllByName(host);if(all.length==0||Arrays.stream(all).anyMatch(address->address instanceof Inet4Address&&!publicAddress(address)))throw new UnknownHostException("Vendor host resolves to a non-public address");var addresses=Arrays.stream(all).filter(VideoVendorHttp::publicAddress).toArray(InetAddress[]::new);if(addresses.length==0)throw new UnknownHostException("Vendor host requires public IPv4");return addresses;}
    public record Response(int status,byte[] body){}
    private interface Consume<T>{T consume(int status,InputStream input,long declared)throws IOException;}
    private <T>T request(String url,Set<String> hosts,String method,Map<String,String> headers,String form,Consume<T> consumer)throws IOException{
        URI uri=validate(url,hosts);InetAddress[] pinned=approved(uri.getHost());DnsResolver resolver=new DnsResolver(){public InetAddress[] resolve(String host)throws UnknownHostException{if(!uri.getHost().equalsIgnoreCase(host))throw new UnknownHostException("Vendor redirect rejected");return pinned.clone();}public String resolveCanonicalHostname(String host){return host;}};
        var pool=PoolingHttpClientConnectionManagerBuilder.create().setDnsResolver(resolver).setMaxConnTotal(1).setMaxConnPerRoute(1).build();
        try(var client=HttpClients.custom().setConnectionManager(pool).disableRedirectHandling().disableAutomaticRetries().setDefaultRequestConfig(RequestConfig.custom().setConnectionRequestTimeout(Timeout.ofSeconds(5)).setConnectTimeout(Timeout.ofSeconds(8)).setResponseTimeout(Timeout.ofSeconds(15)).build()).build()){
            HttpUriRequestBase request="POST".equals(method)?new HttpPost(uri):new HttpGet(uri);request.setHeader("Accept-Encoding","identity");request.setHeader("User-Agent","SmartTracker-Video/1");
            for(var header:headers.entrySet()){if(!Set.of("Authorization","X-API-Key","Accept").contains(header.getKey())||header.getValue().contains("\r")||header.getValue().contains("\n"))throw new IllegalArgumentException("Invalid vendor authorization header");request.setHeader(header.getKey(),header.getValue());}
            if(form!=null)request.setEntity(new StringEntity(form,ContentType.APPLICATION_FORM_URLENCODED));
            var deadline=DEADLINES.schedule(request::cancel,75,java.util.concurrent.TimeUnit.SECONDS);
            try{return client.execute(request,response->{try(var input=response.getEntity()==null?InputStream.nullInputStream():response.getEntity().getContent()){return consumer.consume(response.getCode(),input,response.getEntity()==null?0:response.getEntity().getContentLength());}});}finally{deadline.cancel(false);}
        }
    }
    public Response json(String url,Set<String> hosts,Map<String,String> headers)throws IOException{return request(url,hosts,"GET",headers,null,(status,input,declared)->{if(declared>2*1024*1024)throw new IOException("Vendor response exceeds its limit");byte[] bytes=input.readNBytes(2*1024*1024+1);if(bytes.length>2*1024*1024)throw new IOException("Vendor response exceeds its limit");return new Response(status,bytes);});}
    public Response token(String url,Set<String> hosts,String form)throws IOException{return request(url,hosts,"POST",Map.of(),form,(status,input,declared)->{byte[] bytes=input.readNBytes(65537);if(bytes.length>65536)throw new IOException("Vendor token response exceeds its limit");return new Response(status,bytes);});}
    public long media(String url,Set<String> hosts,Path target,Runnable heartbeat)throws IOException{return request(url,hosts,"GET",Map.of(),null,(status,input,declared)->{if(status!=200||declared>MAX_MEDIA)throw new IOException("Vendor media is unavailable or oversized");long total=0,next=8*1024*1024,deadline=System.nanoTime()+60_000_000_000L;try(var output=Files.newOutputStream(target,StandardOpenOption.CREATE_NEW)){byte[] bytes=new byte[65536];int count;while((count=input.read(bytes))!=-1){total+=count;if(total>MAX_MEDIA||System.nanoTime()>deadline)throw new IOException("Vendor media exceeds its transfer budget");output.write(bytes,0,count);if(total>=next){heartbeat.run();next=total+8*1024*1024;}}}if(total<1||declared>=0&&total!=declared)throw new IOException("Vendor media size mismatch");return total;});}
}
