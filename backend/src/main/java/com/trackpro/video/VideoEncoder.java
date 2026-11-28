package com.trackpro.video;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Bounded, shell-free encoder. Output progress is independent of receiving input packets. */
final class VideoEncoder implements AutoCloseable {
    private final Process process;
    private final ArrayBlockingQueue<byte[]> pending=new ArrayBlockingQueue<>(100);
    private final AtomicLong queuedBytes=new AtomicLong();
    private final AtomicBoolean closed=new AtomicBoolean();
    private final VideoFlv flv=new VideoFlv();
    private final String codec;
    private volatile long lastProgress;
    private final Thread writer,progress,errors;
    private volatile String diagnostic="";
    VideoEncoder(String executable,String rtspPath,String codec)throws IOException {
        this(executable,rtspPath,codec,1280);
    }
    VideoEncoder(String executable,String rtspPath,String codec,int maxWidth)throws IOException {
        if(!Set.of("h264","hevc").contains(codec)||!rtspPath.matches("rtsp://127\\.0\\.0\\.1:[0-9]{1,5}/native-[a-f0-9]{32}"))throw new IllegalArgumentException("Invalid internal video publisher");
        if(maxWidth!=640&&maxWidth!=1280)throw new IllegalArgumentException("Invalid video output width");
        this.codec=codec;
        var command=new ArrayList<>(List.of(executable,"-hide_banner","-loglevel","error","-nostdin","-max_alloc","33554432","-threads","1","-filter_threads","1","-fflags","+genpts+discardcorrupt","-analyzeduration","1000000","-probesize","1000000"));
        if("hevc".equals(codec))command.addAll(List.of("-use_wallclock_as_timestamps","1"));
        command.addAll(List.of("-f","h264".equals(codec)?"flv":"hevc","-i","pipe:0","-an","-vf","scale=w='min("+maxWidth+",iw)':h=-2","-c:v","libx264","-preset","ultrafast","-tune","zerolatency","-pix_fmt","yuv420p","-threads","1","-bf","0","-g","25","-r","25","-f","rtsp","-rtsp_transport","tcp","-progress","pipe:1",rtspPath));
        process=new ProcessBuilder(command).start();
        writer=new Thread(this::write,"video-encoder-input");writer.setDaemon(true);
        progress=new Thread(this::readProgress,"video-encoder-progress");progress.setDaemon(true);
        errors=new Thread(this::readErrors,"video-encoder-errors");errors.setDaemon(true);writer.start();progress.start();errors.start();
    }
    void offer(RecorderFrames.Frame frame){
        if(closed.get()||!process.isAlive()||!codec.equals(frame.codec()))throw new IllegalStateException("Video encoder is unavailable");
        byte[] bytes="h264".equals(codec)?flv.encode(frame):frame.annexB();
        if(queuedBytes.addAndGet(bytes.length)>8*1024*1024){queuedBytes.addAndGet(-bytes.length);close();throw new IllegalStateException("Video encoder input exceeded its limit");}
        if(!pending.offer(bytes)){queuedBytes.addAndGet(-bytes.length);close();throw new IllegalStateException("Video encoder is too slow");}
    }
    boolean alive(){return !closed.get()&&process.isAlive();}
    long lastProgress(){return lastProgress;}
    String diagnostic(){return diagnostic;}
    private void readErrors(){try(var input=process.getErrorStream()){byte[] buffer=new byte[1024];int length;while((length=input.read(buffer))>=0){String next=diagnostic+new String(buffer,0,length,java.nio.charset.StandardCharsets.UTF_8);diagnostic=next.substring(Math.max(0,next.length()-4096));}}catch(IOException ignored){}}
    private void write(){
        try(var output=process.getOutputStream()){
            while(!closed.get()){byte[] bytes=pending.poll(1,TimeUnit.SECONDS);if(bytes!=null){queuedBytes.addAndGet(-bytes.length);output.write(bytes);output.flush();}}
        }catch(IOException|InterruptedException stopped){if(stopped instanceof InterruptedException)Thread.currentThread().interrupt();}
        finally{close();}
    }
    private void readProgress(){
        long previous=-1;
        try(var input=new BufferedReader(new InputStreamReader(process.getInputStream(),java.nio.charset.StandardCharsets.US_ASCII))){
            String line;while((line=input.readLine())!=null){if(line.startsWith("out_time_us=")){try{long value=Long.parseLong(line.substring(12));if(value>previous){previous=value;lastProgress=System.currentTimeMillis();}}catch(NumberFormatException ignored){}}}
        }catch(IOException ignored){}finally{close();}
    }
    @Override public void close(){
        if(closed.compareAndSet(false,true)){
            process.destroyForcibly();writer.interrupt();pending.clear();queuedBytes.set(0);
        }
        try{process.waitFor(2,TimeUnit.SECONDS);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
    }
}
