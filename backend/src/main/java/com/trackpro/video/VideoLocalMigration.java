package com.trackpro.video;

import java.io.IOException;
import org.springframework.stereotype.Service;

/** Explicit, bounded and idempotent legacy discovery. Upload leases provide restart-safe processing. */
@Service
public class VideoLocalMigration {
    public record Result(int inspected,int queued,int alreadyKnown,int requiresReview){}
    private final VideoLocalFiles files;private final VideoMediaCatalogue catalogue;
    private String cursor="";
    public VideoLocalMigration(VideoLocalFiles files,VideoMediaCatalogue catalogue){this.files=files;this.catalogue=catalogue;}
    public synchronized Result scan(int maximum)throws IOException{
        int inspected=0,queued=0,known=0,review=0;
        var batch=files.inventory(maximum,cursor);if(batch.isEmpty())cursor="";
        for(var identity:batch){
            inspected++;
            cursor=VideoLocalFiles.identity(identity);
            try{if(catalogue.stage(files.read(identity[0],identity[1])))queued++;else known++;}
            catch(IOException|RuntimeException invalid){review++;}
        }
        return new Result(inspected,queued,known,review);
    }
}
