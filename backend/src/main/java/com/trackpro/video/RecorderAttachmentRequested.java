package com.trackpro.video;
import java.util.UUID;
public record RecorderAttachmentRequested(UUID device,String identifier,UUID requestId){
    public RecorderAttachmentRequested(UUID device,String identifier){this(device,identifier,null);}
}
