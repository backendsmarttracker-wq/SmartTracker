package com.trackpro.video;

import com.trackpro.mettax.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class RecorderTransportTest {
    @TempDir Path directory;
    static int port()throws IOException{try(var socket=new ServerSocket(0)){return socket.getLocalPort();}}
    static MettaCodec.Message read(InputStream input)throws IOException{int value;do{value=input.read();if(value<0)throw new EOFException();}while(value!=0x7e);var bytes=new ByteArrayOutputStream();bytes.write(value);while((value=input.read())>=0){bytes.write(value);if(value==0x7e)return MettaCodec.decode(bytes.toByteArray());}throw new EOFException();}
    static void send(Socket socket,int id,int sequence,int version,byte[] body)throws IOException{socket.getOutputStream().write(MettaCodec.encode(new MettaCodec.Message(id,"999000123456",sequence,version,1,1,body)));}
    @Test void legacyAndModernRecordersMustAuthenticateBeforeLocationAndCapabilityTraffic()throws Exception{
        for(int version:new int[]{-1,1}){
            int port=port();var properties=new RecorderProperties(true,port,5020,2121,32000,32007,"127.0.0.1","127.0.0.1");var identities=mock(RecorderIdentityService.class);var commands=mock(RecorderCommandService.class);var reports=mock(MettaReportService.class);var connections=new MettaConnections();
            var identity=new RecorderIdentityService.Identity(UUID.randomUUID(),UUID.randomUUID(),"999000123456",1,null);when(identities.registrationCode(identity.terminal())).thenReturn("a".repeat(32));when(identities.authenticate(eq(identity.terminal()),any(byte[].class),eq(version))).thenReturn(identity);
            var server=new RecorderControlServer(properties,identities,commands,connections,reports);server.afterPropertiesSet();
            try{
                try(var unauthenticated=new Socket("127.0.0.1",port)){unauthenticated.setSoTimeout(5000);send(unauthenticated,0x0200,1,version,new byte[28]);assertEquals(-1,unauthenticated.getInputStream().read());}
                try(var socket=new Socket("127.0.0.1",port)){socket.setSoTimeout(5000);send(socket,0x0100,2,version,new byte[version<0?25:76]);var registration=read(socket.getInputStream());assertEquals(0x8100,registration.id());assertEquals(0,registration.body()[2]);
                    byte[] code="a".repeat(32).getBytes(StandardCharsets.US_ASCII);byte[] auth=version<0?code:new MettaCodec.Writer().u8(code.length).bytes(code).bytes(new byte[35]).array();send(socket,0x0102,3,version,auth);assertEquals(0x8001,read(socket.getInputStream()).id());assertTrue(connections.online(identity.device()));
                    byte[] capabilities={6,1,0,1,0,80,1,98,1,32};send(socket,0x1003,4,version,capabilities);assertEquals(0x8001,read(socket.getInputStream()).id());verify(commands).capabilities(eq(identity),argThat(bytes->Arrays.equals(bytes,capabilities)));
                    send(socket,0x0200,5,version,new byte[28]);assertEquals(0x8001,read(socket.getInputStream()).id());verify(reports).accept(eq(identity.device()),argThat(message->message.id()==0x0200),eq("jt808"),eq(identity));
                }
            }finally{server.destroy();}
        }
    }
    @Test void ftpAcceptsOnlyAdmittedPassiveUploadsAndRefusesActiveOrDownloadCommands()throws Exception{
        int port=port();var properties=new RecorderProperties(true,5019,5020,port,32000,32007,"127.0.0.1","127.0.0.1");var requests=mock(RecorderRecordingService.class);UUID request=UUID.randomUUID();
        var grant=new RecorderRecordingService.Grant(request,new RecorderIdentityService.Identity(UUID.randomUUID(),UUID.randomUUID(),"999000123456",1,null));var allowance=new RecorderRecordingService.Allowance(request,UUID.randomUUID(),"clip.mp4",UUID.randomUUID(),4);
        when(requests.authorize("a".repeat(32),"b".repeat(48))).thenReturn(grant);when(requests.open(grant,"clip.mp4")).thenReturn(allowance);var received=new AtomicReference<byte[]>();when(requests.complete(eq(grant),eq(allowance),any(Path.class))).thenAnswer(invocation->{received.set(Files.readAllBytes(invocation.getArgument(2)));return allowance.media();});
        var server=new RecorderFtpServer(properties,requests,directory.toString());server.afterPropertiesSet();
        try(var control=new Socket("127.0.0.1",port)){
            control.setSoTimeout(5000);var input=new BufferedReader(new InputStreamReader(control.getInputStream(),StandardCharsets.US_ASCII));var output=new PrintWriter(control.getOutputStream(),true,StandardCharsets.US_ASCII);
            assertTrue(input.readLine().startsWith("220"));output.print("RETR clip.mp4\r\n");output.flush();assertTrue(input.readLine().startsWith("530"));
            output.print("USER "+"a".repeat(32)+"\r\n");output.flush();assertTrue(input.readLine().startsWith("331"));output.print("PASS "+"b".repeat(48)+"\r\n");output.flush();assertTrue(input.readLine().startsWith("230"));
            for(String forbidden:new String[]{"PORT 127,0,0,1,7,7","RETR clip.mp4","DELE clip.mp4","LIST"}){output.print(forbidden+"\r\n");output.flush();assertTrue(input.readLine().startsWith("502"));}
            output.print("EPSV\r\n");output.flush();String passive=input.readLine();assertTrue(passive.startsWith("229"));int passivePort=Integer.parseInt(passive.substring(passive.indexOf("|||")+3,passive.lastIndexOf('|')));
            try(var data=new Socket("127.0.0.1",passivePort)){output.print("STOR clip.mp4\r\n");output.flush();assertTrue(input.readLine().startsWith("150"));data.getOutputStream().write(new byte[]{1,2,3,4});data.shutdownOutput();assertTrue(input.readLine().startsWith("226"));}
            assertArrayEquals(new byte[]{1,2,3,4},received.get());output.print("QUIT\r\n");output.flush();assertTrue(input.readLine().startsWith("221"));
        }finally{server.destroy();}
    }
}
