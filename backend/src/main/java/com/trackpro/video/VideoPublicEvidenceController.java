package com.trackpro.video;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/v1/public/video-evidence")
public class VideoPublicEvidenceController {
    private final VideoEvidenceShares shares;
    public VideoPublicEvidenceController(VideoEvidenceShares shares){this.shares=shares;}
    @GetMapping("/{id}") public ResponseEntity<VideoEvidenceShares.View> view(@PathVariable UUID id,@RequestHeader(value="X-Evidence-Token",required=false) String token){return ResponseEntity.ok().header("Cache-Control","private, no-store").header("Referrer-Policy","no-referrer").body(shares.view(id,token));}
    @GetMapping("/{id}/file") public ResponseEntity<byte[]> file(@PathVariable UUID id,@RequestHeader(value="X-Evidence-Token",required=false) String token,@RequestHeader(value="Range",required=false) String range){return shares.file(id,token,range);}
}
