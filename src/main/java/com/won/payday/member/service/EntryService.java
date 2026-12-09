package com.won.payday.member.service;

import com.won.payday.global.domain.FinanceEnums.FinanceConnectionStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.dto.EntryData;
import com.won.payday.mydata.domain.FinanceConnection;
import com.won.payday.mydata.repository.FinanceConnectionRepository;
import com.won.payday.mydata.service.MockMydataService;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class EntryService implements CustomerEntry {
    // #60 합성 원천의 기관 코드와 대조한 내부 코드. API enum과 혼용하지 않는다.
    private static final Set<String> REQUIRED_INSTITUTIONS =
            Set.of("0010001", "MOCK:WOORI_CARD", "MOCK:SECURITIES");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final FinanceConnectionRepository connections;
    private final Clock authenticationClock;
    private final MockMydataService mockMydata;
    private final OnboardingService onboarding;

    @Transactional
    @Override
    public EntryData getEntry(long userId) {
        try {
            if (mockMydata.enabled()) return onboarding.entry(userId);
            // #15 호환 경로: 모의 조회 검토안 비활성 환경에서 분석 허용을 의미하지 않는다.
            if (!hasValidConnections(userId)) {
                return new EntryData(EntryData.Next.CONNECT, false);
            }
            // #16·#18/API-11에서 유효 조회 그룹, 계좌·급여 설정, 지출 확인 완료를
            // 증명하는 계약이 연결되기 전에는 DASHBOARD를 추정해서 반환하지 않는다.
            return new EntryData(EntryData.Next.SETTINGS, false);
        } catch (DataAccessException unavailable) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
    }

    // 현재 연결 증빙만 확인한다. 분석 승인이나 API-11 완료 검증으로 사용하지 않는다.
    boolean hasValidConnections(long userId) {
        OffsetDateTime now = OffsetDateTime.now(authenticationClock);
        Set<String> valid = new HashSet<>();
        Set<String> seen = new HashSet<>();
        for (FinanceConnection connection : connections.findAllOwnedByUserId(userId)) {
            String code = connection.getInstitutionCode();
            if (!REQUIRED_INSTITUTIONS.contains(code)) continue;
            if (!seen.add(code) || !Long.valueOf(userId).equals(connection.getUserId())) return false;
            if (isValid(connection, now)) valid.add(code);
        }
        return valid.equals(REQUIRED_INSTITUTIONS);
    }

    private boolean isValid(FinanceConnection connection, OffsetDateTime now) {
        if (connection.getStatus() != FinanceConnectionStatus.CONNECTED
                || connection.getRevokedAt() != null
                || connection.getConsentedAt() == null || connection.getConsentedAt().isAfter(now)
                || connection.getConsentExpiresAt() == null || !connection.getConsentExpiresAt().isAfter(now)
                || connection.getTermsVersion() == null || connection.getTermsVersion().isBlank()
                || connection.getConsentScopes() == null) return false;
        try {
            List<?> scopes = JSON.readValue(connection.getConsentScopes(), List.class);
            // 실제 scope 집합·약관 버전·유효 조회 그룹 정책은 #16에서 확정한다.
            return scopes != null && !scopes.isEmpty()
                    && scopes.stream().allMatch(s -> s instanceof String v && !v.isBlank());
        } catch (RuntimeException invalidScopes) {
            return false;
        }
    }
}
