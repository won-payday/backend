package com.won.payday.member.domain;

import com.won.payday.global.domain.CreatedTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "users", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"email"}),
        @UniqueConstraint(columnNames = {"login_id"})
    })
@Check(name = "ck_users_erd_v21", constraints =
    "(login_id ~ '^[A-Za-z0-9]{1,10}$')")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PaydayUser extends CreatedTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "login_id", nullable = false, length = 10)
    private String loginId;

    @Column(name = "email", nullable = true, length = 254)
    private String email;

    @Getter(AccessLevel.NONE)
    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    /** 인증 전용. REST/AI에 비밀번호 해시를 전달하지 않는다. */
    public String passwordHashForAuthentication() { return passwordHash; }
}
