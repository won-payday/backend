package com.won.payday.member.controller;

import com.won.payday.global.security.CustomerPrincipal;
import com.won.payday.member.domain.PaydayUser;
import com.won.payday.member.repository.PaydayUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class AuthProfileControllerTest {
    @Test
    void returnsNameOfAuthenticatedCustomer() {
        var users = mock(PaydayUserRepository.class);
        var user = mock(PaydayUser.class);
        when(users.findById(42L)).thenReturn(Optional.of(user));
        when(user.getName()).thenReturn("홍길동");
        var response = new MockHttpServletResponse();
        var result = new AuthProfileController(users).profile(new CustomerPrincipal(42L), response);
        assertEquals("user_42", result.data().userId());
        assertEquals("홍길동", result.data().name());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        verify(users).findById(42L);
    }
}
