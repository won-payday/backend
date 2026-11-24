package com.won.lifeplanning.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

/**
 * 엔티티의 생성·수정 시각(created_at, updated_at)을 자동으로 채웁니다.
 */
@Configuration
@EnableJpaAuditing
public class JpaConfig {
}
