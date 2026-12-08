package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.junit.jupiter.api.Assertions.*;

class StudentSignupAccessTest {
    private static final String ORIGIN="https://student.example.invalid";
    private MockHttpServletRequest request() {
        var req=new MockHttpServletRequest("POST","/api/v1/auth/signup");
        req.setSecure(true);
        req.addHeader("X-Payday-Student","1");
        req.addHeader("X-Payday-Browser","1");
        req.addHeader("Sec-Fetch-Site","same-origin");
        req.addHeader("Origin",ORIGIN);
        return req;
    }
    @Test void defaultOffAndInvalidOriginFailClosed() {
        var response=new MockHttpServletResponse();
        assertFalse(new StudentSignupAccess(false,"").requireIfRequested(new MockHttpServletRequest(),response));
        for(var gate:java.util.List.of(new StudentSignupAccess(false,ORIGIN),
                new StudentSignupAccess(true,"https://student.example.invalid/path")))
            assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,assertThrows(BusinessException.class,
                    ()->gate.requireIfRequested(request(),response)).getErrorCode());
    }
    @Test void approvedSameOriginOnly() {
        var gate=new StudentSignupAccess(true,ORIGIN);
        var response=new MockHttpServletResponse();
        assertTrue(gate.requireIfRequested(request(),response));
        assertEquals("no-store",response.getHeader("Cache-Control"));
        var http=request();http.setSecure(false);
        var duplicates=request();duplicates.addHeader("X-Payday-Student","1");
        var cross=request();cross.addHeader("Origin","https://other.example.invalid");
        var cookie=request();cookie.setCookies(new Cookie("__Host-payday-session","synthetic"));
        var auth=request();auth.addHeader("Authorization","Bearer synthetic");
        for(var invalid:java.util.List.of(http,duplicates,cross,cookie,auth))
            assertEquals(ErrorCode.FORBIDDEN,assertThrows(BusinessException.class,
                    ()->gate.requireIfRequested(invalid,new MockHttpServletResponse())).getErrorCode());
    }
}
