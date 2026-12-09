package com.won.payday.member.repository;

import com.won.payday.member.domain.PaydayUser;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 로그인 ID 기준 조회. 이메일은 기존 선택 정보이며 로그인에 사용하지 않는다. */
public interface PaydayUserRepository extends JpaRepository<PaydayUser, Long> {
    Optional<PaydayUser> findByLoginId(String loginId);

    // 인증 주체 자체를 잠가 동일 고객의 동의·조회 요청을 여러 WAS에서 직렬화한다.
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select u from PaydayUser u where u.id = :userId")
    Optional<PaydayUser> lockAuthenticatedCustomer(@org.springframework.data.repository.query.Param("userId") Long userId);
}
