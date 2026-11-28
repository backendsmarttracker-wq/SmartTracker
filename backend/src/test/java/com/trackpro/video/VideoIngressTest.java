package com.trackpro.video;

import com.trackpro.mettax.*;
import java.net.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class VideoIngressTest {
    static byte[] video(String terminal){return new MettaCodec.Writer().u32(0x30316364).u8(0x81).u8(98).u16(1).bytes(HexFormat.of().parseHex(terminal)).u8(1).u8(0).u64(1000).u16(0).u16(200).u16(5).bytes(new byte[]{0,0,1,0x65,1}).array();}
    @Test void videoRequiresTheNativeAuthenticatedControlSessionAndAValidViewingAdmission()throws Exception{
        int controlPort=RecorderTransportTest.port(),mediaPort=RecorderTransportTest.port();
        var identities=mock(RecorderIdentityService.class);var connections=new MettaConnections();var commands=mock(RecorderCommandService.class);var reports=mock(MettaReportService.class);var manager=mock(VideoLiveManager.class);
        var identity=new RecorderIdentityService.Identity(UUID.randomUUID(),UUID.randomUUID(),"999000123456",1,null);
        when(identities.authenticate(eq(identity.terminal()),any(byte[].class),eq(-1))).thenReturn(identity);
        var control=new RecorderControlServer(new RecorderProperties(true,controlPort,5020,2121,32000,32007,"127.0.0.1","127.0.0.1"),identities,commands,connections,reports);
        var ingress=new VideoLiveIngress(new VideoLiveProperties(true,mediaPort,8555,8888,8889,9997,"ffmpeg",2,2),connections,control,manager);
        control.afterPropertiesSet();ingress.afterPropertiesSet();
        try{
            try(var unauthenticated=new Socket("127.0.0.1",mediaPort)){unauthenticated.setSoTimeout(5000);unauthenticated.getOutputStream().write(video(identity.terminal()));assertEquals(-1,unauthenticated.getInputStream().read());verifyNoInteractions(manager);}
            try(var terminal=new Socket("127.0.0.1",controlPort)){
                terminal.setSoTimeout(5000);RecorderTransportTest.send(terminal,0x0102,1,-1,"a".repeat(32).getBytes(java.nio.charset.StandardCharsets.US_ASCII));assertEquals(0x8001,RecorderTransportTest.read(terminal.getInputStream()).id());assertTrue(control.connected(identity.device()));
                try(var media=new Socket("127.0.0.1",mediaPort)){
                    byte[] bytes=video(identity.terminal());media.getOutputStream().write(bytes,0,13);media.getOutputStream().flush();media.getOutputStream().write(bytes,13,bytes.length-13);
                    verify(manager,timeout(5000)).receive(eq(identity.device()),argThat(packet->packet.channel()==1&&Arrays.equals(packet.body(),new byte[]{0,0,1,0x65,1})));
                }
                try(var wrongTerminal=new Socket("127.0.0.1",mediaPort)){wrongTerminal.setSoTimeout(5000);wrongTerminal.getOutputStream().write(video("999000123457"));assertEquals(-1,wrongTerminal.getInputStream().read());}
                doThrow(new IllegalArgumentException("Viewing lease expired")).when(manager).receive(eq(identity.device()),any());
                try(var denied=new Socket("127.0.0.1",mediaPort)){denied.setSoTimeout(5000);denied.getOutputStream().write(video(identity.terminal()));assertEquals(-1,denied.getInputStream().read());}
                var legacy=new io.netty.channel.embedded.EmbeddedChannel();connections.authenticated(new MettaConnections.Session(identity.device(),identity.terminal(),-1,legacy));assertFalse(control.connected(identity.device()));
                try(var replaced=new Socket("127.0.0.1",mediaPort)){replaced.setSoTimeout(5000);replaced.getOutputStream().write(video(identity.terminal()));assertEquals(-1,replaced.getInputStream().read());}
                finally{legacy.finishAndReleaseAll();}
                verify(manager,times(2)).receive(eq(identity.device()),any());
            }
        }finally{ingress.destroy();control.destroy();}
    }
}
