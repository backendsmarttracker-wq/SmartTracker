package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.stereotype.Service;

/** Only bounded local files and selected demuxers are admitted; media references cannot make network requests. */
@Service
public class VideoEvidenceTranscoder {
    public static final long MAX_INPUT=128L*1024*1024,MAX_PLAYABLE=128L*1024*1024,MAX_PREVIEW=4L*1024*1024;
    public record Probe(String codec,int width,int height,Double duration,Double frameRate,boolean image,boolean timingVerified){}
    public static final class Review extends IOException {public Review(String message){super(message);}}
    private static final String FORMATS="mov,mp4,m4a,3gp,3g2,mj2,matroska,webm,avi,mpeg,mpegts,h264,hevc,image2,jpeg_pipe,png_pipe,webp_pipe";
    private final VideoProcessingProperties properties;private final ObjectMapper json;
    public VideoEvidenceTranscoder(VideoProcessingProperties properties,ObjectMapper json){this.properties=properties;this.json=json;}
    private static void local(Path input)throws IOException{if(Files.isSymbolicLink(input)||!Files.isRegularFile(input,LinkOption.NOFOLLOW_LINKS)||Files.size(input)<1||Files.size(input)>MAX_INPUT)throw new Review("Evidence is outside the processing size limit");}
    private byte[] run(String executable,List<String> arguments,int seconds)throws IOException{
        var command=new ArrayList<String>();if(System.getProperty("os.name","").toLowerCase(Locale.ROOT).contains("linux"))command.addAll(List.of("nice","-n","15"));command.add(executable);command.addAll(arguments);
        Process process=new ProcessBuilder(command).redirectErrorStream(true).start();var capture=Executors.newSingleThreadExecutor(task->{var thread=new Thread(task,"video-evidence-process-output");thread.setDaemon(true);return thread;});
        Future<byte[]> output=capture.submit(()->{try(var stream=process.getInputStream()){return stream.readNBytes(65537);}});
        try{
            if(!process.waitFor(seconds,TimeUnit.SECONDS))throw new Review("Evidence conversion exceeded its time limit");
            byte[] bytes=output.get(2,TimeUnit.SECONDS);if(bytes.length>65536)throw new Review("Media processor output exceeded its limit");
            if(process.exitValue()!=0)throw new Review("Recorder media is unsupported or could not be decoded");return bytes;
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("Evidence processing interrupted");}
        catch(ExecutionException|TimeoutException unavailable){throw new IOException("Evidence processor output unavailable");}
        finally{if(process.isAlive())process.destroyForcibly();try{process.waitFor(2,TimeUnit.SECONDS);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}output.cancel(true);capture.shutdownNow();}
    }
    private static List<String> inputOptions(){return List.of("-hide_banner","-loglevel","error","-max_alloc","33554432","-threads","1","-protocol_whitelist","file,pipe","-format_whitelist",FORMATS);}
    public Probe probe(Path input)throws IOException{
        local(input);var command=new ArrayList<>(inputOptions());command.addAll(List.of("-select_streams","v:0","-show_entries","stream=codec_name,width,height,avg_frame_rate,r_frame_rate:format=duration,format_name","-of","json",input.toAbsolutePath().toString()));
        var result=json.readTree(run(properties.ffprobe(),command,20));var streams=result.path("streams");if(!streams.isArray()||streams.size()!=1)throw new Review("Evidence has no supported video or image track");var stream=streams.get(0);String codec=stream.path("codec_name").asText();int width=stream.path("width").asInt(),height=stream.path("height").asInt();
        if(width<1||height<1||width>8192||height>8192||(long)width*height>16777216)throw new Review("Evidence resolution exceeds the processing limit");
        boolean image=Set.of("mjpeg","png","webp").contains(codec);if(!image&&!Set.of("h264","hevc","mpeg4","mpeg2video","h263").contains(codec))throw new Review("Evidence video codec is not supported");
        Double duration=number(result.path("format").path("duration").asText());if(duration!=null&&(duration<0||duration>86400))throw new Review("Evidence duration exceeds the processing limit");
        Double fps=rate(stream.path("avg_frame_rate").asText());if(fps==null)fps=rate(stream.path("r_frame_rate").asText());
        String format=result.path("format").path("format_name").asText();return new Probe(codec,width,height,duration,fps,image,image||duration!=null&&!Set.of("h264","hevc").contains(format));
    }
    public Path playable(Path input,Path directory,Probe probe)throws IOException{
        if(probe.image())throw new Review("Still images do not need a playable video copy");Path output=directory.resolve("PLAYABLE.mp4");var command=new ArrayList<>(inputOptions());command.add("-nostdin");
        if(!probe.timingVerified()&&probe.frameRate()!=null)command.addAll(List.of("-r",Double.toString(probe.frameRate())));
        command.addAll(List.of("-i",input.toAbsolutePath().toString(),"-map","0:v:0","-map","0:a:0?","-filter_threads","1","-vf","scale=w='min(1920,iw)':h=-2"+(probe.frameRate()!=null&&probe.frameRate()>30?",fps=30":""),"-c:v","libx264","-threads","1","-preset","veryfast","-pix_fmt","yuv420p","-bf","0","-c:a","aac","-ac","1","-ar","16000","-b:a","48k","-movflags","+faststart","-fs",Long.toString(MAX_PLAYABLE+1),"-y",output.toAbsolutePath().toString()));
        run(properties.ffmpeg(),command,properties.timeoutSeconds());if(!Files.isRegularFile(output)||Files.size(output)<1||Files.size(output)>MAX_PLAYABLE)throw new Review("Playable evidence exceeds the processing size limit");
        Probe converted=probe(output);if(!converted.codec().equals("h264")||converted.duration()!=null&&probe.duration()!=null&&Math.abs(converted.duration()-probe.duration())>Math.max(2,probe.duration()*.01))throw new Review("Playable evidence duration could not be verified");return output;
    }
    public Path preview(Path input,Path directory,int width)throws IOException{
        if(!Set.of(480,960,1920).contains(width))throw new IllegalArgumentException("Unsupported evidence preview size");local(input);Path output=directory.resolve("PREVIEW_"+width+".webp");var command=new ArrayList<>(inputOptions());command.addAll(List.of("-nostdin","-i",input.toAbsolutePath().toString(),"-frames:v","1","-filter_threads","1","-vf","scale=w='min("+width+",iw)':h=-2","-c:v","libwebp","-threads","1","-quality","80","-fs",Long.toString(MAX_PREVIEW+1),"-y",output.toAbsolutePath().toString()));
        run(properties.ffmpeg(),command,30);if(!Files.isRegularFile(output)||Files.size(output)<1||Files.size(output)>MAX_PREVIEW)throw new Review("Evidence preview exceeds its size limit");var result=probe(output);if(!result.codec().equals("webp")||result.width()>width)throw new Review("Evidence preview could not be verified");return output;
    }
    private static Double number(String value){try{double number=Double.parseDouble(value);return Double.isFinite(number)?number:null;}catch(NumberFormatException invalid){return null;}}
    private static Double rate(String value){try{String[] parts=value.split("/",-1);double rate=parts.length==2?Double.parseDouble(parts[0])/Double.parseDouble(parts[1]):Double.parseDouble(value);return Double.isFinite(rate)&&rate>0&&rate<=120?rate:null;}catch(NumberFormatException invalid){return null;}}
}
