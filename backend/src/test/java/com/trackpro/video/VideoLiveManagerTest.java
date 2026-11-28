package com.trackpro.video;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VideoLiveManagerTest {
    VideoLiveSessions sessions;RecorderIdentityService identities;RecorderCommandService commands;VideoLiveManager manager;
    UUID device=UUID.randomUUID(),organisation=UUID.randomUUID();RecorderIdentityService.Identity identity;
    @BeforeEach void setup(){
        sessions=mock(VideoLiveSessions.class);identities=mock(RecorderIdentityService.class);commands=mock(RecorderCommandService.class);identity=new RecorderIdentityService.Identity(device,organisation,"999000123456",1,null);
        when(identities.transport(device)).thenReturn(identity);when(sessions.hasViewers(any())).thenReturn(true);
        when(commands.managed(any(),anyString(),any(),any())).thenAnswer(call->new RecorderCommandService.Result(call.getArgument(3),call.getArgument(1),"SENT",1,0,"{}",null,Instant.now()));
        manager=new VideoLiveManager(sessions,identities,commands,new RecorderProperties(true,5019,5020,2121,53000,53031,"example.test","192.0.2.1"),new VideoLiveProperties(true,5264,8555,8888,8889,9997,"ffmpeg",4,4),new ObjectMapper());
    }
    VideoLiveSessions.Stream stream(String state,int attempts,Instant start,int channel){return new VideoLiveSessions.Stream(UUID.randomUUID(),device,organisation,1,channel,"SD",state,attempts,start,null,null);}
    @AfterEach void close(){manager.destroy();}
    @Test void serialisesStartsAcrossChannelsOfTheSameRecorder(){
        var first=stream("QUEUED",0,null,1);var second=stream("QUEUED",0,null,2);when(sessions.active()).thenReturn(List.of(first,second));manager.tick();
        verify(sessions).started(first.id());verify(sessions,never()).started(second.id());
        verify(commands).managed(eq(identity),eq("live"),argThat(args->args.path("channel").asInt()==1&&args.path("tcpPort").asInt()==5264&&args.path("streamType").asInt()==1),any());
    }
    @Test void stopsRecorderAndEndsStreamWhenLastViewerLeaves(){
        var stream=stream("PLAYING",1,Instant.now(),1);when(sessions.active()).thenReturn(List.of(stream));when(sessions.hasViewers(stream.id())).thenReturn(false);manager.tick();
        verify(commands).managed(eq(identity),eq("liveControl"),argThat(args->args.path("control").asInt()==0),any());verify(sessions).ended(stream.id());verify(sessions,never()).started(any());
    }
    @Test void silentRecorderExhaustsDurableRetryBudgetAndExposesFailure(){
        var stream=stream("STARTING",4,Instant.now().minusSeconds(35),1);when(sessions.active()).thenReturn(List.of(stream));manager.tick();
        verify(sessions).state(eq(stream.id()),eq("FAILED"),contains("bounded recovery"));verify(sessions,never()).started(any());verify(commands,never()).managed(any(),eq("live"),any(),any());
    }
    @Test void revokedRecorderCannotKeepAnExistingViewingAdmission(){
        var stream=stream("PLAYING",1,Instant.now(),1);when(sessions.active()).thenReturn(List.of(stream));when(identities.transport(device)).thenThrow(new IllegalArgumentException("Revoked"));manager.tick();
        verify(sessions).ended(stream.id());verifyNoInteractions(commands);
    }
    @Test void packetBurstsReuseABoundedAdmissionAndClosingTheViewerInvalidatesIt(){
        var stream=stream("STARTING",1,Instant.now(),1);when(sessions.admitted(device,1)).thenReturn(stream).thenThrow(new IllegalArgumentException("Viewer closed"));
        for(int n=0;n<20;n++)manager.receive(device,new com.trackpro.mettax.MettaMedia.Packet("999000123456",1,98,0,0,n,1000+n*40,new byte[]{0,0,1,0x41,1}));
        verify(sessions,times(1)).admitted(device,1);when(sessions.active()).thenReturn(List.of(stream));when(sessions.hasViewers(stream.id())).thenReturn(false);manager.tick();
        assertThrows(IllegalArgumentException.class,()->manager.receive(device,new com.trackpro.mettax.MettaMedia.Packet("999000123456",1,98,0,0,21,2000,new byte[]{0,0,1,0x41,1})));
        verify(sessions,times(2)).admitted(device,1);
    }
    VideoLiveSessions.Stream playback(String state,boolean paused){return new VideoLiveSessions.Stream(UUID.randomUUID(),device,organisation,1,1,"SD",state,1,"QUEUED".equals(state)?null:Instant.now().minusSeconds(60),null,null,new VideoLiveSessions.Playback(UUID.randomUUID(),Instant.parse("2026-11-28T10:00:00Z"),Instant.parse("2026-11-28T10:05:00Z"),1,paused));}
    @Test void playbackUsesRecordingCommandsAndTheLastViewerStopsRecordingPlayback(){
        var stream=playback("QUEUED",false);when(sessions.active()).thenReturn(List.of(stream));manager.tick();verify(commands).managed(eq(identity),eq("playback"),argThat(args->args.path("mediaType").asInt()==2&&args.path("storageType").asInt()==1&&args.path("startTime").asText().equals("2026-11-28T11:00")),any());
        when(sessions.hasViewers(stream.id())).thenReturn(false);manager.tick();verify(commands).managed(eq(identity),eq("playbackControl"),argThat(args->args.path("control").asInt()==2),any());verify(sessions).ended(stream.id());
    }
    @Test void deliberatePauseDoesNotTriggerRecoveryAndSeekCannotLeaveTheAdmittedWindow(){
        var stream=playback("PLAYING",true);UUID viewer=UUID.randomUUID();when(sessions.active()).thenReturn(List.of(stream));manager.tick();verifyNoInteractions(commands);when(sessions.playbackControl(viewer)).thenReturn(stream);
        assertThrows(com.trackpro.exception.BadRequestException.class,()->manager.playbackControl(viewer,"seek",stream.playback().start().minusSeconds(1)));verifyNoInteractions(commands);
        manager.playbackControl(viewer,"resume",null);verify(commands).managed(eq(identity),eq("playbackControl"),argThat(args->args.path("control").asInt()==0),any());verify(sessions).paused(stream.id(),false);
    }
}
