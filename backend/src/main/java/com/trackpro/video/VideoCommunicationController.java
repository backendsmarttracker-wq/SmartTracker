package com.trackpro.video;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/video/recorders/{device}")
public class VideoCommunicationController {
    private final RecorderCommandService commands;private final ObjectMapper json;
    public VideoCommunicationController(RecorderCommandService commands,ObjectMapper json){this.commands=commands;this.json=json;}
    public record Message(UUID requestId,String text,boolean speak){}
    public record Passthrough(UUID requestId,Integer type,String payloadHex){}
    @PostMapping("/messages") public RecorderCommandService.Result text(@PathVariable UUID device,@RequestBody Message request){if(request.text()==null||request.text().isBlank()||request.text().length()>1024)throw new com.trackpro.exception.BadRequestException("Enter a driver message of at most 1024 characters");return commands.send(device,"text",json.createObjectNode().put("text",request.text()).put("flags",request.speak()?12:4),request.requestId());}
    @PostMapping("/passthrough") public RecorderCommandService.Result passthrough(@PathVariable UUID device,@RequestBody Passthrough request){VideoCabinService.administrator();if(request.type()==null||request.payloadHex()==null||!request.payloadHex().matches("(?:[a-fA-F0-9]{2}){0,512}"))throw new com.trackpro.exception.BadRequestException("Choose a peripheral type and at most 512 hexadecimal bytes");return commands.send(device,"passthrough",json.createObjectNode().put("type",request.type()).put("dataHex",request.payloadHex()),request.requestId());}
}
