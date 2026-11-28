package com.trackpro.video;

import java.io.IOException;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/video/cabin")
public class VideoCabinController {
    private final VideoCabinService cabin;private final VideoCabinSocket socket;
    public VideoCabinController(VideoCabinService cabin,VideoCabinSocket socket){this.cabin=cabin;this.socket=socket;}
    @PostMapping("/sessions/{id}/ticket") public VideoCabinSocket.Grant ticket(@PathVariable UUID id){return socket.ticket(id);}
    @GetMapping("/policy") public VideoCabinService.Policy policy(@RequestParam UUID deviceId){return cabin.policy(deviceId);}
    @PutMapping("/policy") public VideoCabinService.Policy policy(@RequestParam UUID deviceId,@RequestBody VideoCabinService.Policy policy){return cabin.policy(deviceId,policy);}
    @PostMapping("/sessions") public VideoCabinService.Session start(@RequestBody VideoCabinService.Start request){return cabin.start(request);}
    @GetMapping("/sessions/{id}") public VideoCabinService.Session status(@PathVariable UUID id){return cabin.session(id);}
    @DeleteMapping("/sessions/{id}") public VideoCabinService.Session stop(@PathVariable UUID id){return cabin.stop(id);}
    @GetMapping("/sessions/{id}/audio") public ResponseEntity<byte[]> audio(@PathVariable UUID id){byte[] bytes=cabin.audio(id);return ResponseEntity.status(bytes.length==0?204:200).contentType(MediaType.APPLICATION_OCTET_STREAM).header("Cache-Control","private, no-store").header("X-Content-Type-Options","nosniff").body(bytes.length==0?null:bytes);}
    @PostMapping(value="/sessions/{id}/talk",consumes=MediaType.APPLICATION_OCTET_STREAM_VALUE) public Map<String,Object> talk(@PathVariable UUID id,jakarta.servlet.http.HttpServletRequest request)throws IOException{byte[] bytes=request.getInputStream().readNBytes(1901);if(bytes.length>1900)throw new com.trackpro.exception.BadRequestException("Talkback frame exceeds 1900 bytes");return cabin.talk(id,bytes);}
}
