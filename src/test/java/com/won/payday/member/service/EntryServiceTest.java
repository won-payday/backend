package com.won.payday.member.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.won.payday.global.domain.FinanceEnums.FinanceConnectionStatus;
import com.won.payday.member.dto.EntryData;
import com.won.payday.mydata.domain.FinanceConnection;
import com.won.payday.mydata.repository.FinanceConnectionRepository;
import com.won.payday.mydata.service.MockMydataService;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EntryServiceTest {
    private static final long OWNER = 1L;
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-01T12:00:00Z");
    private final FinanceConnectionRepository repo = mock(FinanceConnectionRepository.class);
    private final EntryService service = new EntryService(repo, Clock.fixed(NOW.toInstant(), ZoneOffset.UTC), mock(MockMydataService.class), mock(OnboardingService.class));

    private FinanceConnection connection(String code) {
        var c = mock(FinanceConnection.class);
        when(c.getUserId()).thenReturn(OWNER);
        when(c.getInstitutionCode()).thenReturn(code);
        when(c.getStatus()).thenReturn(FinanceConnectionStatus.CONNECTED);
        when(c.getConsentedAt()).thenReturn(NOW.minusDays(1));
        when(c.getConsentExpiresAt()).thenReturn(NOW.plusDays(1));
        when(c.getTermsVersion()).thenReturn("test-terms");
        when(c.getConsentScopes()).thenReturn("[\"TEST_SCOPE\"]");
        return c;
    }

    @Test
    @DisplayName("세 기관 미연결 또는 만료이면 CONNECT로 이동한다")
    void disconnected() {
        when(repo.findAllOwnedByUserId(OWNER)).thenReturn(List.of());
        assertEquals(new EntryData(EntryData.Next.CONNECT, false), service.getEntry(OWNER));
        var bank = connection("0010001");
        var card = connection("MOCK:WOORI_CARD");
        var securities = connection("MOCK:SECURITIES");
        when(securities.getConsentExpiresAt()).thenReturn(NOW);
        when(repo.findAllOwnedByUserId(OWNER)).thenReturn(List.of(bank, card, securities));
        assertEquals(new EntryData(EntryData.Next.CONNECT, false), service.getEntry(OWNER));
        verify(repo, times(2)).findAllOwnedByUserId(OWNER);
    }

    @Test
    @DisplayName("현재 유효한 세 연결이 있어도 설정 완료 근거 없이 DASHBOARD를 반환하지 않는다")
    void connectedButUnconfirmedSetup() {
        var bank = connection("0010001");
        var card = connection("MOCK:WOORI_CARD");
        var securities = connection("MOCK:SECURITIES");
        when(repo.findAllOwnedByUserId(OWNER)).thenReturn(List.of(bank, card, securities));
        assertEquals(new EntryData(EntryData.Next.SETTINGS, false), service.getEntry(OWNER));
        when(card.getRevokedAt()).thenReturn(NOW);
        assertEquals(new EntryData(EntryData.Next.CONNECT, false), service.getEntry(OWNER));
    }

    @Test
    @DisplayName("타 고객·잘못된 동의 범위·중복 기관은 유효 연결로 인정하지 않는다")
    void invalidEvidence() {
        var bank = connection("0010001");
        var card = connection("MOCK:WOORI_CARD");
        var securities = connection("MOCK:SECURITIES");
        when(repo.findAllOwnedByUserId(OWNER)).thenReturn(List.of(bank, card, securities));
        when(card.getUserId()).thenReturn(2L);
        assertFalse(service.hasValidConnections(OWNER));
        when(card.getUserId()).thenReturn(OWNER);
        when(card.getConsentScopes()).thenReturn("[]");
        assertFalse(service.hasValidConnections(OWNER));
        when(card.getConsentScopes()).thenReturn("[\"TEST_SCOPE\"]");
        when(repo.findAllOwnedByUserId(OWNER)).thenReturn(List.of(bank, bank, card, securities));
        assertFalse(service.hasValidConnections(OWNER));
    }
}
