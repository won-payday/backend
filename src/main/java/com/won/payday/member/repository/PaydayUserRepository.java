package com.won.payday.member.repository;

import com.won.payday.member.domain.PaydayUser;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface PaydayUserRepository extends JpaRepository<PaydayUser, Long> {
    Optional<PaydayUser> findByEmail(String email);
}
