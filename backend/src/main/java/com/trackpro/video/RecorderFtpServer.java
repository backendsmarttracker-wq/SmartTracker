package com.trackpro.video;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.springframework.beans.factory.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Receive-only passive FTP: no directory browsing, active-mode connections, downloads, rename or delete. */
@Component @ConditionalOnProperty(name="trackpro.video.recorder.enabled",havingValue="true")
public class RecorderFtpServer implements InitializingBean,DisposableBean {
    private static final long SPOOL_LIMIT=1024L*1024*1024;
    private final RecorderProperties properties;private final RecorderRecordingService requests;private final Path spool;
    private final Set<Session> sessions=ConcurrentHashMap.newKeySet();private final Set<Integer> reserved=ConcurrentHashMap.newKeySet();private final Map<InetAddress,AtomicInteger> perAddress=new ConcurrentHashMap<>();private final AtomicLong spoolBytes=new AtomicLong();private final AtomicInteger sessionCount=new AtomicInteger();
    private final ExecutorService acceptor=Executors.newSingleThreadExecutor(task->{var thread=new Thread(task,"recorder-ftp-accept");thread.setDaemon(true);return thread;});
    private final ThreadPoolExecutor workers=new ThreadPoolExecutor(16,16,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(16),task->{var thread=new Thread(task,"recorder-ftp-session");thread.setDaemon(true);return thread;},new ThreadPoolExecutor.AbortPolicy());
    private volatile ServerSocket listener;
    public RecorderFtpServer(RecorderProperties properties,RecorderRecordingService requests,@Value("${trackpro.mettax.upload-directory:./uploads/mettax}")String directory){this.properties=properties;this.requests=requests;spool=Path.of(directory).toAbsolutePath().normalize().resolve("recorder-spool");}
    @Override public void afterPropertiesSet()throws IOException{
        Files.createDirectories(spool);if(Files.isSymbolicLink(spool))throw new IOException("Invalid recording spool directory");
        try(var entries=Files.newDirectoryStream(spool,"recording-*.part")){for(Path file:entries)if(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))spoolBytes.addAndGet(Files.size(file));}
        listener=new ServerSocket();listener.bind(new InetSocketAddress("0.0.0.0",properties.ftpPort()));acceptor.execute(()->{
            while(!listener.isClosed())try{
                Socket socket=listener.accept();InetAddress address=socket.getInetAddress();int total=sessionCount.incrementAndGet(),same=perAddress.computeIfAbsent(address,ignored->new AtomicInteger()).incrementAndGet();
                var session=new Session(socket);sessions.add(session);
                if(total>16||same>4){try{session.reply("421 Receiver is busy");}finally{session.close();}continue;}
                try{workers.execute(session);}catch(RejectedExecutionException busy){session.close();}
            }catch(IOException failure){if(listener.isClosed())break;}
        });
    }
    private final class Session implements Runnable,AutoCloseable {
        private final Socket control;private final AtomicBoolean closed=new AtomicBoolean();private volatile ServerSocket passive;private volatile Socket data;
        private volatile RecorderRecordingService.Grant grant;private String user="";private boolean utf8;private int attempts;private final long authDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
        Session(Socket socket){control=socket;}
        void reply(String text)throws IOException{control.getOutputStream().write((text+"\r\n").getBytes(StandardCharsets.US_ASCII));control.getOutputStream().flush();}
        String line(InputStream input)throws IOException{
            var bytes=new ByteArrayOutputStream();int value;
            while(true){if(grant==null){long left=authDeadline-System.nanoTime();if(left<=0)throw new SocketTimeoutException("FTP authentication deadline");control.setSoTimeout((int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(left)));}value=input.read();if(value==-1||value=='\n')break;if(value==0||value<9||value>13&&value<32||bytes.size()>=4096)throw new IOException("Invalid FTP control line");if(value!='\r')bytes.write(value);}
            if(value==-1&&bytes.size()==0)return null;return new String(bytes.toByteArray(),utf8?StandardCharsets.UTF_8:com.trackpro.mettax.MettaCodec.GBK);
        }
        @Override public void run(){
            try{control.setSoTimeout(120000);control.setTcpNoDelay(true);reply("220 Smart Tracker recording receiver");var input=new BufferedInputStream(control.getInputStream(),8192);String line;int count=0;
                while(!closed.get()&&(line=line(input))!=null){if(++count>1024)break;int split=line.indexOf(' ');String verb=(split<0?line:line.substring(0,split)).toUpperCase(Locale.ROOT),argument=split<0?"":line.substring(split+1);
                    try{command(verb,argument);}catch(Exception refused){closePassive();if(!closed.get())reply(grant==null?"530 Login refused":"550 Recording request refused");}
                }
            }catch(IOException ignored){}finally{close();}
        }
        void command(String verb,String argument)throws Exception{
            switch(verb){
                case "QUIT"->{reply("221 Goodbye");close();return;}
                case "USER"->{if(grant!=null)throw new IllegalArgumentException("Already authenticated");user=argument;reply("331 Password required");return;}
                case "PASS"->{if(grant!=null||++attempts>3){close();return;}grant=requests.authorize(user,argument);control.setSoTimeout(120000);reply("230 Request authenticated");return;}
                case "SYST"->{reply("215 UNIX Type: L8");return;}
                case "FEAT"->{reply("211-Extensions\r\n EPSV\r\n UTF8\r\n211 End");return;}
            }
            if(grant==null){reply("530 Login required");return;}requests.validate(grant);
            switch(verb){
                case "PASV","EPSV"->openPassive(verb.equals("EPSV"));
                case "TYPE"->{if(!Set.of("I","A").contains(argument.toUpperCase(Locale.ROOT)))throw new IllegalArgumentException("Unsupported type");reply("200 Type accepted");}
                case "OPTS"->{if(!argument.equalsIgnoreCase("UTF8 ON"))throw new IllegalArgumentException("Unsupported option");utf8=true;reply("200 UTF8 enabled");}
                case "NOOP"->reply("200 OK");
                case "PWD"->reply("257 \"/requests/"+grant.id()+"\"");
                case "CWD"->{if(!Set.of(".","/","/requests/"+grant.id(),"requests/"+grant.id()).contains(argument))throw new IllegalArgumentException("Invalid recording destination");reply("250 Directory selected");}
                case "STOR"->receive(argument);
                default->reply("502 Command not supported");
            }
        }
        void openPassive(boolean extended)throws IOException{
            closePassive();if(closed.get())throw new IOException("Session closed");
            for(int port=properties.passiveFrom();port<=properties.passiveTo();port++){
                if(!reserved.add(port))continue;ServerSocket candidate=new ServerSocket();
                try{candidate.bind(new InetSocketAddress("0.0.0.0",port));candidate.setSoTimeout(30000);passive=candidate;if(closed.get()){closePassive();throw new IOException("Session closed");}
                    if(extended)reply("229 Entering Extended Passive Mode (|||"+port+"|)");else reply("227 Entering Passive Mode ("+properties.publicIpv4().replace('.',',')+","+(port>>8)+","+(port&255)+")");return;
                }catch(IOException busy){reserved.remove(port);candidate.close();if(passive==candidate)passive=null;if(closed.get())throw busy;}
            }
            reply("425 No passive port available");
        }
        void receive(String name)throws Exception{
            if(passive==null){reply("425 Use PASV or EPSV first");return;}
            String prefix="/requests/"+grant.id()+"/";if(name.startsWith(prefix))name=name.substring(prefix.length());
            var allowance=requests.open(grant,name);long reservedBytes=allowance.limit();boolean budget=false;Path target=null;
            try{
                budget=true;if(spoolBytes.addAndGet(reservedBytes)>SPOOL_LIMIT)throw new IOException("Temporary recording capacity reached");
                target=Files.createTempFile(spool,"recording-",".part");reply("150 Ready to receive recording");
                long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(15),acceptDeadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30),checked=0,total=0;
                while(data==null){long remaining=acceptDeadline-System.nanoTime();if(remaining<=0)throw new SocketTimeoutException("Passive connection deadline");passive.setSoTimeout((int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(remaining)));Socket incoming=passive.accept();if(!incoming.getInetAddress().equals(control.getInetAddress()))incoming.close();else data=incoming;}
                byte[] buffer=new byte[65536];
                try(var output=Files.newOutputStream(target,StandardOpenOption.WRITE);var input=data.getInputStream()){
                    while(true){long now=System.nanoTime();if(now>=deadline)throw new SocketTimeoutException("Recording deadline exceeded");data.setSoTimeout((int)Math.max(1,Math.min(30000,TimeUnit.NANOSECONDS.toMillis(deadline-now))));if(now-checked>=TimeUnit.SECONDS.toNanos(2)){requests.renew(grant,allowance);checked=now;}int read=input.read(buffer);if(read<0)break;total+=read;if(total>allowance.limit())throw new IOException("Recording exceeds admitted byte length");output.write(buffer,0,read);}
                }
                requests.complete(grant,allowance,target);reply("226 Recording received");
            }finally{
                closePassive();try{requests.release(allowance);}catch(RuntimeException deferred){}long retained=0;
                if(target!=null)try{Files.deleteIfExists(target);}catch(IOException notRemoved){try{if(Files.isRegularFile(target,LinkOption.NOFOLLOW_LINKS))retained=Files.size(target);}catch(IOException unknownSize){retained=reservedBytes;}}
                if(budget)spoolBytes.addAndGet(retained-reservedBytes);
            }
        }
        void closePassive(){Socket incoming=data;data=null;if(incoming!=null)try{incoming.close();}catch(IOException ignored){}ServerSocket socket=passive;passive=null;if(socket!=null){reserved.remove(socket.getLocalPort());try{socket.close();}catch(IOException ignored){}}}
        @Override public void close(){if(!closed.compareAndSet(false,true))return;closePassive();try{control.close();}catch(IOException ignored){}sessions.remove(this);sessionCount.decrementAndGet();perAddress.computeIfPresent(control.getInetAddress(),(ignored,count)->count.decrementAndGet()==0?null:count);}
    }
    public void abortRequest(UUID request){sessions.forEach(session->{if(session.grant!=null&&request.equals(session.grant.id()))session.close();});}
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=300000) public void cleanOrphans(){
        long before=System.currentTimeMillis()-TimeUnit.MINUTES.toMillis(30);int seen=0;
        try(var entries=Files.newDirectoryStream(spool,"recording-*.part")){for(Path path:entries){if(++seen>1000)break;if(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.getLastModifiedTime(path).toMillis()<before){long bytes=Files.size(path);if(Files.deleteIfExists(path))spoolBytes.addAndGet(-bytes);}}}catch(IOException ignored){}
    }
    @Override public void destroy(){if(listener!=null)try{listener.close();}catch(IOException ignored){}sessions.forEach(Session::close);acceptor.shutdownNow();workers.shutdownNow();}
}
