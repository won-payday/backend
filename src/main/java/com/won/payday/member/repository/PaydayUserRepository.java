package com.won.payday.member.repository;

import com.won.payday.member.domain.PaydayUser;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 로그인 ID 기준 조회. 이메일은 기존 선택 정보이며 로그인에 사용하지 않는다. */
public interface PaydayUserRepository extends JpaRepository<PaydayUser, Long> {
    Optional<PaydayUser> findByLoginId(String loginId);
}
