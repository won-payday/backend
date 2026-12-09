package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.JwtTokenService;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.dto.SignupInput;
import java.security.SecureRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/** 가입 트랜잭션 커밋 이후 기존 로그인과 같은 JWT 응답을 발급한다. */
@Service
@RequiredArgsConstructor
public class SignupService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SignupCatalog catalog;
    private final SignupProvisioner provisioner;
    private final PasswordVerifier passwords;
    private final JwtTokenService tokens;
    private final SignupAdmission admission;

    public LoginData signup(SignupInput input) {
        return signup(input, false);
    }

    /** 학생 선택은 승인된 서버 진입점에서만 전달한다. 요청 본문의 persona는 받지 않는다. */
    public LoginData signup(SignupInput input, boolean student) {
        validate(input, student);
        tokens.requireConfigured();
        if(student)catalog.requireStudentPrepared();else catalog.requirePrepared();
        // 유효 입력도 승인된 접근 경계·WAS별 호출량/동시 처리 제한을 통과해야 DB/BCrypt에 접근한다.
        try (var permit = admission.acquire()) {
            var now=provisioner.databaseNow();
            var approved = student?catalog.requireStudentSelection(now):catalog.requireSelection(now);
            String hash = passwords.encodeForSignup(input.password());
            String persona = student ? "P01" : SignupCatalog.PERSONAS.get(RANDOM.nextInt(SignupCatalog.PERSONAS.size()));
            var created = provisioner.createSelected(input, hash, approved, persona, catalog.maxAccounts());
            // create()는 별도 Spring 트랜잭션 프록시에서 정상 커밋된 뒤 반환된다.
            return new LoginData(tokens.issue(created.owner(), hash), "Bearer", JwtTokenService.EXPIRES_IN_SECONDS,
                    new LoginData.User("user_" + created.owner(), created.name()));
        } catch (DataAccessException unavailable) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
    }

    static void validate(SignupInput input) {
        validate(input, false);
    }

    static void validate(SignupInput input, boolean student) {
        if (input == null || input.loginId() == null || !input.loginId().matches("^[A-Z0-9]{1,10}$")
                || input.name() == null || input.name().isBlank() || input.name().length() > 100
                || input.name().codePoints().anyMatch(Character::isISOControl)
                || input.password() == null || input.password().isBlank() || input.password().length() < 8
                || input.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (student ? !StudentSignupAccess.isStudentLoginId(input.loginId()) : reservedLoginId(input.loginId())) {
            throw new BusinessException(ErrorCode.LOGIN_ID_UNAVAILABLE);
        }
    }

    static boolean reservedLoginId(String loginId) {
        return loginId.matches("PAYDAY[0-9]*|P0[1-5]") || DemoAccountBatch.isReserved(loginId)
                || JudgeAccessService.reserved(loginId) || loginId.startsWith("STU");
    }
}
