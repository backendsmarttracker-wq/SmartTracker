package com.trackpro.controller;

import com.trackpro.exception.GlobalExceptionHandler;
import com.trackpro.service.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** The server never invents a key for engine control: a lost response could otherwise be resent as a new command. */
class EngineControlIdempotencyTest {
    final DeviceControlService control=mock(DeviceControlService.class);
    final MockMvc mvc=MockMvcBuilders.standaloneSetup(new DeviceController(mock(DeviceService.class),control,mock(DeviceDirectoryService.class)))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
    final UUID device=UUID.randomUUID();
    @Test void missingOrInvalidKeyIsRejectedWithAClearMessageBeforeTheService()throws Exception{
        for(String action:List.of("immobilise","mobilise")){
            mvc.perform(post("/api/v1/devices/"+device+"/"+action)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(containsString("Idempotency-Key")));
            mvc.perform(post("/api/v1/devices/"+device+"/"+action).header("Idempotency-Key","")).andExpect(status().isBadRequest());
            mvc.perform(post("/api/v1/devices/"+device+"/"+action).header("Idempotency-Key","retry-1")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(containsString("Idempotency-Key")));
        }
        verifyNoInteractions(control);
    }
    @Test void suppliedKeyIsPassedThroughUnchanged()throws Exception{
        var key=UUID.randomUUID();when(control.mobilise(device,key)).thenReturn(Map.of("status","PENDING"));
        mvc.perform(post("/api/v1/devices/"+device+"/mobilise").header("Idempotency-Key",key.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
        verify(control).mobilise(device,key);verify(control,never()).immobilise(any(),any());
    }
}
