package com.trackpro.security;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;

class BoundedRequestFilterTest {
    @Test void declaredAndChunkedOversizedBodiesStopBeforeDispatch()throws Exception {
        for(boolean chunked:new boolean[]{false,true}){
            var request=new MockHttpServletRequest("POST","/api/v1/webhooks/resend"){@Override public long getContentLengthLong(){return chunked?-1:super.getContentLengthLong();}};
            request.setContent(new byte[65537]);var response=new MockHttpServletResponse();new BoundedRequestFilter().doFilter(request,response,(req,res)->fail("Oversized request reached handler"));assertEquals(413,response.getStatus());
        }
    }
    @Test void validRawUtf8BodyReachesHandlerUnchanged()throws Exception {
        byte[] body="{\"message\":\"Lagos café\"}".getBytes(StandardCharsets.UTF_8);
        var request=new MockHttpServletRequest("POST","/api/v1/webhooks/resend");request.setContentType("application/json");request.setContent(body);
        new BoundedRequestFilter().doFilter(request,new MockHttpServletResponse(),(req,res)->assertArrayEquals(body,req.getInputStream().readAllBytes()));
    }
    @Test void formFieldsAndQueryParametersSurviveTheSizeCheck()throws Exception {
        var request=new MockHttpServletRequest("POST","/api/v1/sms/inbound/africastalking");request.setContentType("application/x-www-form-urlencoded");request.setQueryString("source=callback");request.setContent("from=%2B2348000000000&text=Device+ready".getBytes(StandardCharsets.UTF_8));
        new BoundedRequestFilter().doFilter(request,new MockHttpServletResponse(),(req,res)->{assertEquals("+2348000000000",req.getParameter("from"));assertEquals("Device ready",req.getParameter("text"));assertEquals("callback",req.getParameter("source"));});
    }
    @Test void deeplyNestedOrMalformedJsonNeverReachesTheParser()throws Exception {
        for(String body:new String[]{"{broken","{\"x\":".repeat(40)+"0"+"}".repeat(40),"[]"}){
            var request=new MockHttpServletRequest("POST","/api/v1/auth/login");request.setContentType("application/json");request.setContent(body.getBytes(StandardCharsets.UTF_8));var response=new MockHttpServletResponse();
            new BoundedRequestFilter().doFilter(request,response,(req,res)->fail("Invalid body reached handler"));assertEquals(400,response.getStatus());
        }
    }
    @Test void unrelatedUploadsAreNotBufferedByTheCallbackGuard()throws Exception {
        var request=new MockHttpServletRequest("POST","/api/v1/document-files");request.setContent(new byte[100000]);var dispatched=new AtomicBoolean();new BoundedRequestFilter().doFilter(request,new MockHttpServletResponse(),(req,res)->dispatched.set(true));assertTrue(dispatched.get());
    }
}
