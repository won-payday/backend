package com.won.payday.global.security;

import com.won.payday.admin.service.AdminAccess;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.presentation.service.PresentationAccess;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PresentationAuthenticationFilterTest {
    private static final String PATH="/api/v1/presentation/heartbeat",ORIGIN="https://demo.example.invalid";
    private static final Instant NOW=Instant.parse("2026-12-09T00:00:00Z");
    private final JwtTokenService tokens=mock(JwtTokenService.class);
    private final PaydayUserRepository users=mock(PaydayUserRepository.class);
    private static String key(){byte[] b=new byte[32];new SecureRandom().nextBytes(b);return Base64.getUrlEncoder().withoutPadding().encodeToString(b);}
    private AdminAccess admin(){
        return new AdminAccess(Clock.fixed(NOW,ZoneOffset.UTC),true,true,key(),key(),ORIGIN,
                NOW.minusSeconds(30).toString(),NOW.plusSeconds(600).toString(),"",key(),key(),key(),key());
    }
    private JwtAuthenticationFilter filter(PresentationAccess p,AdminAccess a){
        return new JwtAuthenticationFilter(tokens,users,new SecurityErrorWriter(),key(),key(),(owner,id)->false,a,p);
    }
    private MockHttpServletRequest request(){
        var req=new MockHttpServletRequest("POST",PATH);req.setSecure(true);
        req.addHeader("Origin",ORIGIN);req.addHeader("Sec-Fetch-Site","same-origin");req.addHeader("X-Payday-Guest","1");
        return req;
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}
    private void reject(JwtAuthenticationFilter f,MockHttpServletRequest r,int code)throws Exception{
        var response=new MockHttpServletResponse();
        f.doFilter(r,response,(a,b)->fail("anonymous gateway bypass"));
        assertEquals(code,response.getStatus());assertEquals("no-store",response.getHeader(HttpHeaders.CACHE_CONTROL));
    }
    @Test void onlyExplicitAnonymousSameOriginNoCustomerLookup()throws Exception{
        var a=admin();var p=new PresentationAccess(a,true,true,UUID.randomUUID().toString());var f=filter(p,a);
        var normal=request();normal.setCookies(new jakarta.servlet.http.Cookie("payday_access","irrelevant"));
        var reached=new java.util.concurrent.atomic.AtomicBoolean();
        var response=new MockHttpServletResponse();
        f.doFilter(normal,response,(r,s)->{
            assertNull(SecurityContextHolder.getContext().getAuthentication());reached.set(true);
        });
        assertTrue(reached.get());
        assertEquals(200,response.getStatus());
        var auth=request();auth.addHeader("Authorization","Bearer "+key());reject(f,auth,403);
        var insecure=request();insecure.setSecure(false);reject(f,insecure,403);
        var cross=request();cross.removeHeader("Origin");cross.addHeader("Origin","https://other.invalid");reject(f,cross,403);
        var duplicate=request();duplicate.addHeader("X-Payday-Guest","1");reject(f,duplicate,403);
        var query=request();query.setQueryString("token=ignored");reject(f,query,403);
        var large=request();large.setContent(new byte[4097]);reject(f,large,400);
        reject(filter(new PresentationAccess(a,false,true,UUID.randomUUID().toString()),a),request(),503);
        reject(filter(new PresentationAccess(a,true,false,UUID.randomUUID().toString()),a),request(),503);
        reject(filter(new PresentationAccess(a,true,true,"bad"),a),request(),503);
        verifyNoInteractions(tokens,users);
    }
    @Test void localConcurrencyIsBounded(){
        var p=new PresentationAccess(admin(),true,true,UUID.randomUUID().toString());
        for(int i=0;i<4;i++)assertTrue(p.enter());
        assertFalse(p.enter());p.leave();assertTrue(p.enter());
        for(int i=0;i<4;i++)p.leave();
    }

    @Test void eventEndingDuringOriginLookupReturnsCommon503()throws Exception{
        var a=admin();
        var p=mock(PresentationAccess.class);
        when(p.active()).thenReturn(true);
        when(p.origin()).thenThrow(new com.won.payday.global.exception.BusinessException(
                com.won.payday.global.exception.ErrorCode.TEMPORARILY_UNAVAILABLE));
        reject(filter(p,a),request(),503);
        verifyNoInteractions(tokens,users);
    }
}
