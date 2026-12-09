package com.won.payday.global.security;

import com.won.payday.admin.service.AdminAccess;
import com.won.payday.member.repository.PaydayUserRepository;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(OutputCaptureExtension.class)
class AdminAuthenticationFilterTest {
    private static final Instant NOW=Instant.parse("2026-12-09T01:00:00Z");
    private static final String ORIGIN="https://admin.example.invalid";
    private static final String PATH="/api/v1/internal/admin/users";
    private final String key=random(),ticketKey=random(),bank=random(),deposit=random(),jwt=random(),invite=random();
    private final PaydayUserRepository users=mock(PaydayUserRepository.class);
    private final JwtTokenService tokens=mock(JwtTokenService.class);

    private static String random() {
        byte[] raw=new byte[32];new SecureRandom().nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }
    private AdminAccess access(boolean on,boolean approved,String value,String signing,Instant end,String targets) {
        return new AdminAccess(Clock.fixed(NOW,ZoneOffset.UTC),on,approved,value,signing,ORIGIN,
                NOW.minusSeconds(30).toString(),end.toString(),targets,jwt,bank,deposit,invite);
    }
    private AdminAccess valid(){return access(true,true,key,ticketKey,NOW.plusSeconds(600),"7:PAYDAY02:JUDGE:P02");}
    private JwtAuthenticationFilter filter(AdminAccess access) {
        return new JwtAuthenticationFilter(tokens,users,new SecurityErrorWriter(),bank,deposit,(owner,id)->false,access);
    }
    private MockHttpServletRequest request(String method,String path,String bearer) {
        var r=new MockHttpServletRequest(method,path);
        r.setSecure(true);r.addHeader("X-Payday-Admin","1");r.addHeader("Origin",ORIGIN);
        r.addHeader("Sec-Fetch-Site","same-origin");
        if(bearer!=null)r.addHeader(HttpHeaders.AUTHORIZATION,"Bearer "+bearer);
        return r;
    }
    @AfterEach void clear(){SecurityContextHolder.clearContext();}

    private void reject(AdminAccess access,MockHttpServletRequest req,int status)throws Exception{
        var response=new MockHttpServletResponse();
        filter(access).doFilter(req,response,(a,b)->fail("관리자 요청이 권한 검사 없이 진행됨"));
        assertEquals(status,response.getStatus());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals("no-store",response.getHeader(HttpHeaders.CACHE_CONTROL));
    }

    @Test
    void separateRoleAndFailClosed()throws Exception{
        var response=new MockHttpServletResponse();
        filter(valid()).doFilter(request("GET",PATH,key),response,(a,b)->{
            var auth=SecurityContextHolder.getContext().getAuthentication();
            assertEquals("presentation-operator",auth.getPrincipal());
            assertEquals("ROLE_PRESENTATION_ADMIN",auth.getAuthorities().iterator().next().getAuthority());
        });
        clear();
        for(String wrong:java.util.List.of(bank,deposit,jwt,invite,random()))reject(valid(),request("GET",PATH,wrong),401);
        reject(valid(),request("GET",PATH,null),401);
        reject(access(false,true,key,ticketKey,NOW.plusSeconds(600),""),request("GET",PATH,key),503);
        reject(access(true,false,key,ticketKey,NOW.plusSeconds(600),""),request("GET",PATH,key),503);
        reject(access(true,true,key,key,NOW.plusSeconds(600),""),request("GET",PATH,key),503);
        reject(access(true,true,bank,ticketKey,NOW.plusSeconds(600),""),request("GET",PATH,bank),503);
        reject(access(true,true,key,ticketKey,NOW.minusSeconds(1),""),request("GET",PATH,key),503);
        reject(access(true,true,key,ticketKey,NOW.plusSeconds(600),"7:PAYDAY02:JUDGE:P02,7:PAYDAY03:JUDGE:P03"),
                request("GET",PATH,key),503);
        var insecure=request("GET",PATH,key);insecure.setSecure(false);reject(valid(),insecure,403);
        var duplicated=request("GET",PATH,key);duplicated.addHeader("X-Payday-Admin","1");reject(valid(),duplicated,403);
        var cross=request("POST","/api/v1/internal/admin/payroll/confirm",key);
        cross.removeHeader("Origin");cross.addHeader("Origin","https://other.example.invalid");
        reject(valid(),cross,403);
        var noOrigin=request("POST","/api/v1/internal/admin/payroll/confirm",key);noOrigin.removeHeader("Origin");
        reject(valid(),noOrigin,403);
        var read=request("GET",PATH,key);read.removeHeader("Origin");
        filter(valid()).doFilter(read,new MockHttpServletResponse(),(a,b)->assertNotNull(SecurityContextHolder.getContext().getAuthentication()));
        verifyNoInteractions(tokens,users);
    }

    @Test
    void streamUsesExistingAdminBoundaryAndRequestOnlyAsyncContext() throws Exception {
        String path="/api/v1/internal/admin/events";
        reject(valid(),request("GET",path,bank),401);
        var insecure=request("GET",path,key);insecure.setSecure(false);reject(valid(),insecure,403);
        var cross=request("GET",path,key);cross.removeHeader("Sec-Fetch-Site");
        cross.addHeader("Sec-Fetch-Site","cross-site");reject(valid(),cross,403);
        var validRequest=request("GET",path,key);
        filter(valid()).doFilter(validRequest,new MockHttpServletResponse(),(a,b)->{
            assertTrue(new org.springframework.security.web.context.RequestAttributeSecurityContextRepository()
                    .containsContext(validRequest));
            assertNull(validRequest.getSession(false));
            assertEquals("ROLE_PRESENTATION_ADMIN",SecurityContextHolder.getContext()
                    .getAuthentication().getAuthorities().iterator().next().getAuthority());
        });
        clear();
        var repository=new org.springframework.security.web.context.RequestAttributeSecurityContextRepository();
        var ordinary=request("GET",PATH,key);
        filter(valid()).doFilter(ordinary,new MockHttpServletResponse(),(a,b)->{
            assertNotNull(SecurityContextHolder.getContext().getAuthentication());
            assertFalse(repository.containsContext(ordinary));
            assertNull(ordinary.getSession(false));
        });
        clear();
        var independent=request("GET",path,null);
        assertFalse(repository.containsContext(independent));
        reject(valid(),independent,401);
        verifyNoInteractions(tokens,users);
    }

    @Test
    void commonReadLimitRemainsDistinctFromStreamCapacity() throws Exception{
        var access=valid();
        for(int i=0;i<120;i++)assertTrue(access.admit(false));
        var response=new MockHttpServletResponse();
        filter(access).doFilter(request("GET","/api/v1/internal/admin/events",key),response,
                (a,b)->fail("공통 GET 제한 초과 요청이 스트림에 진입함"));
        assertEquals(429,response.getStatus());
        assertTrue(response.getContentAsString().contains("ADMIN_RATE_LIMIT"));
        assertFalse(response.getContentAsString().contains("ADMIN_SSE_STREAM_LIMIT"));
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verifyNoInteractions(tokens,users);
    }

    @Test
    void signedPreviewAndBoundedRequests(){
        var a=valid();
        byte[] data=UUID.randomUUID().toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        String signed=a.seal(data);
        assertArrayEquals(data,a.open(signed));
        String tampered=(signed.charAt(0)=='A'?"B":"A")+signed.substring(1);
        assertThrows(com.won.payday.global.exception.BusinessException.class,()->a.open(tampered));
        for(int i=0;i<20;i++)assertTrue(a.admit(true));
        assertFalse(a.admit(true));
        for(int i=0;i<120;i++)assertTrue(a.admit(false));
        assertFalse(a.admit(false));
    }

    @Test
    void configurationWarningsDoNotExposeValues(CapturedOutput output) {
        assertFalse(access(false,false,key,ticketKey,NOW.plusSeconds(600),"").active());
        assertFalse(output.getAll().contains("PAYDAY_ADMIN_"));
        assertFalse(access(true,false,key,ticketKey,NOW.plusSeconds(600),"").active());
        assertFalse(access(true,true,"synthetic-private-token",ticketKey,NOW.plusSeconds(600),"").active());
        assertTrue(output.getAll().contains("PAYDAY_ADMIN_APPROVAL_REQUIRED_DISABLED"));
        assertTrue(output.getAll().contains("PAYDAY_ADMIN_CONFIG_INVALID_DISABLED"));
        assertFalse(output.getAll().contains("synthetic-private-token"));
        assertFalse(output.getAll().contains(ticketKey));
        assertFalse(output.getAll().contains(key));
    }
}
