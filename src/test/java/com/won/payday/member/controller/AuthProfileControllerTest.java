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
    void returnsLoginIdOfAuthenticatedCustomerWithoutNickname() {
        var users = mock(PaydayUserRepository.class);
        var user = mock(PaydayUser.class);
        when(users.findById(42L)).thenReturn(Optional.of(user));
        when(user.getLoginId()).thenReturn("PAYDAY");
        var response = new MockHttpServletResponse();
        var result = new AuthProfileController(users).profile(new CustomerPrincipal(42L), response);
        assertEquals("PAYDAY", result.data().loginId());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        verify(users).findById(42L);
    }
}
