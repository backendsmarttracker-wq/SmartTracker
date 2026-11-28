package com.trackpro.video;

import java.io.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** ADTS AAC only; raw vendor audio is never guessed. Output is bounded by the cabin session queue. */
final class RecorderAacDecoder implements AutoCloseable {
    private final Process process;private final BlockingQueue<byte[]> input=new ArrayBlockingQueue<>(16);private final ExecutorService io=Executors.newFixedThreadPool(3,task->{var thread=new Thread(task,"cabin-aac");thread.setDaemon(true);return thread;});private volatile boolean failed;
    RecorderAacDecoder(String ffmpeg,Consumer<byte[]> output)throws IOException{
        process=new ProcessBuilder(List.of(ffmpeg,"-hide_banner","-loglevel","error","-nostdin","-max_alloc","33554432","-threads","1","-probesize","32768","-analyzeduration","1000000","-protocol_whitelist","pipe","-f","aac","-i","pipe:0","-vn","-ac","1","-ar","8000","-f","s16le","pipe:1")).start();
        io.submit(()->{try(var sink=process.getOutputStream()){while(!Thread.currentThread().isInterrupted()){sink.write(input.take());sink.flush();}}catch(Exception stopped){failed=true;}});
        io.submit(()->{try(var source=process.getInputStream()){while(true){byte[] bytes=source.readNBytes(1280);if(bytes.length==0)break;if((bytes.length&1)==0)output.accept(bytes);}}catch(Exception stopped){failed=true;}});
        io.submit(()->{try(var errors=process.getErrorStream()){byte[] ignored=new byte[1024];while(errors.read(ignored)>=0){}}catch(IOException stopped){failed=true;}});
    }
    void offer(byte[] bytes){if(bytes.length<7||bytes.length>8192||(bytes[0]&255)!=255||(bytes[1]&0xf6)!=0xf0||failed||!process.isAlive()||!input.offer(bytes.clone()))throw new IllegalArgumentException("Cabin AAC is unsupported or its decoder is not progressing");}
    @Override public void close(){io.shutdownNow();if(process.isAlive())process.destroyForcibly();try{process.waitFor(2,TimeUnit.SECONDS);}catch(InterruptedException stopped){Thread.currentThread().interrupt();}input.clear();}
}
