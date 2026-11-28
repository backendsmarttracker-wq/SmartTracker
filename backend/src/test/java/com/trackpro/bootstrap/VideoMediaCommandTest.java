package com.trackpro.bootstrap;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VideoMediaCommandTest {
    @Test void onlyBareCommandsAreAllowed(){
        assertDoesNotThrow(()->VideoMediaCommand.validateArguments(new String[]{"video-storage-check"}));
        assertDoesNotThrow(()->VideoMediaCommand.validateArguments(new String[]{"video-media-migrate"}));
        assertDoesNotThrow(()->VideoMediaCommand.validateArguments(new String[]{"video-media-retention"}));
        assertThrows(IllegalArgumentException.class,()->VideoMediaCommand.validateArguments(new String[]{"video-media-migrate","--spring.datasource.password=secret"}));
        assertThrows(IllegalArgumentException.class,()->VideoMediaCommand.validateArguments(new String[]{"migrate"}));
        assertEquals(2,VideoMediaCommand.run(new String[]{"video-storage-check","--endpoint=untrusted"}));
    }
}
