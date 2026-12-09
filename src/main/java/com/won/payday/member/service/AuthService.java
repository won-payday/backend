package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.JwtTokenService;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.dto.LoginInput;
import com.won.payday.member.repository.PaydayUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthService implements CustomerLogin {
    private final PaydayUserRepository users;
    private final PasswordVerifier passwords;
    private final JwtTokenService tokens;

    @Override
    public LoginData login(LoginInput input) {
        tokens.requireConfigured();
        try {
            var user = users.findByLoginId(input.loginId()).orElse(null);
            String hash = user == null ? null : user.passwordHashForAuthentication();
            // 등록되지 않은 ID, 비활성/손상된 해시, 잘못된 비밀번호는 동일 비용/응답.
            if (!passwords.matches(input.password(), hash) || user == null || JudgeAccessService.reserved(input.loginId())) {
                throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
            }
            String accessToken = tokens.issue(user.getId(), hash);
            return new LoginData(accessToken, "Bearer", JwtTokenService.EXPIRES_IN_SECONDS,
                    new LoginData.User("user_" + user.getId(), user.getName()));
        } catch (DataAccessException unavailable) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
    }
}
