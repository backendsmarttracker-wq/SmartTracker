package com.trackpro.video;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/admin/video/operations")
public class VideoOperationsController {
    private final VideoOperationsService operations;
    public VideoOperationsController(VideoOperationsService operations){this.operations=operations;}
    @GetMapping public Map<String,Object> overview(){return operations.overview();}
}
