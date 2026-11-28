package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Uses real local codecs; no recorder, network service or customer media is required. */
@EnabledIfEnvironmentVariable(named="VIDEO_TEST_FFMPEG",matches=".+")
class VideoEvidenceTranscoderIntegrationTest {
    @TempDir Path directory;
    VideoEvidenceTranscoder converter;
    @BeforeEach void setup(){converter=new VideoEvidenceTranscoder(new VideoProcessingProperties(true,System.getenv("VIDEO_TEST_FFMPEG"),System.getenv("VIDEO_TEST_FFPROBE"),30),new ObjectMapper());}
    Path folder(String name)throws Exception{return Files.createDirectory(directory.resolve(name));}
    void ffmpeg(String... arguments)throws Exception{
        var command=new ArrayList<String>();command.add(System.getenv("VIDEO_TEST_FFMPEG"));command.addAll(List.of("-hide_banner","-loglevel","error","-nostdin","-y"));command.addAll(List.of(arguments));
        Path log=directory.resolve(UUID.randomUUID()+".log");Process process=new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try{assertTrue(process.waitFor(30,TimeUnit.SECONDS),"Fixture generation timed out");assertEquals(0,process.exitValue(),()->{try{return Files.readString(log);}catch(Exception failed){return failed.toString();}});}finally{if(process.isAlive())process.destroyForcibly();}
    }
    @Test void rawH264KeepsOriginalAndProducesPlayableCopyAndThreeVerifiedPreviews()throws Exception{
        Path input=directory.resolve("source.data");byte[] original=Files.readAllBytes(Path.of("../tools/fixtures/recorder-simulator.h264"));Files.write(input,original);
        var probe=converter.probe(input);assertEquals("h264",probe.codec());assertFalse(probe.timingVerified());
        Path output=folder("h264");var playable=converter.probe(converter.playable(input,output,probe));assertEquals("h264",playable.codec());assertEquals(176,playable.width());assertTrue(playable.duration()>0);
        for(int width:List.of(480,960,1920)){var preview=converter.probe(converter.preview(input,output,width));assertEquals("webp",preview.codec());assertEquals(176,preview.width());}
        assertArrayEquals(original,Files.readAllBytes(input));
    }
    @Test void hevcAndStillImagesProduceBrowserCompatibleCopiesWithoutChangingOriginals()throws Exception{
        Path hevc=directory.resolve("source.hevc");ffmpeg("-f","lavfi","-i","color=c=blue:s=176x144:r=5:d=1","-c:v","libx265","-threads","1","-x265-params","pools=none:frame-threads=1:log-level=error","-f","hevc",hevc.toString());
        byte[] original=Files.readAllBytes(hevc);var probe=converter.probe(hevc);assertEquals("hevc",probe.codec());assertEquals("h264",converter.probe(converter.playable(hevc,folder("hevc"),probe)).codec());assertArrayEquals(original,Files.readAllBytes(hevc));
        Path photo=directory.resolve("photo.png");ffmpeg("-f","lavfi","-i","color=c=green:s=640x480","-frames:v","1","-threads","1",photo.toString());var image=converter.probe(photo);assertTrue(image.image());assertThrows(VideoEvidenceTranscoder.Review.class,()->converter.playable(photo,directory,image));
        assertEquals(480,converter.probe(converter.preview(photo,folder("photo"),480)).width());
    }
    @Test void malformedMediaAndRemoteReferencePlaylistsAreRejectedWithoutInventingPlayableMedia()throws Exception{
        Path malformed=directory.resolve("broken.data");Files.writeString(malformed,"not recorder media");assertThrows(VideoEvidenceTranscoder.Review.class,()->converter.probe(malformed));
        Path playlist=directory.resolve("remote.m3u8");Files.writeString(playlist,"#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:1,\nhttp://127.0.0.1:1/private\n#EXT-X-ENDLIST\n");assertThrows(VideoEvidenceTranscoder.Review.class,()->converter.probe(playlist));
        assertThrows(IllegalArgumentException.class,()->converter.preview(malformed,directory,400));assertFalse(Files.exists(directory.resolve("PLAYABLE.mp4")));
    }
}
