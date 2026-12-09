package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class SignupAvailability {
    private final SignupCatalog catalog;
    private final SignupAdmission admission;
    private final SignupProvisioner provisioner;
    private final PaydayUserRepository users;

    public boolean available(String loginId) {
        return available(loginId, false);
    }

    public boolean available(String loginId, boolean student) {
        if (loginId == null || !loginId.matches("[A-Z0-9]{1,10}"))
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        if(student)catalog.requireStudentPrepared();else catalog.requirePrepared();
        try (var permit = admission.acquireAvailability()) {
            var now=provisioner.databaseNow();
            if(student)catalog.requireStudentSelection(now);else catalog.requireSelection(now);
            if (student ? !StudentSignupAccess.isStudentLoginId(loginId) : SignupService.reservedLoginId(loginId)) return false;
            return users.findByLoginId(loginId).isEmpty();
        } catch (DataAccessException unavailable) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
    }
}
