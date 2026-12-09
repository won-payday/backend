package com.won.payday.global.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * 에러 코드 목록입니다. 도메인별 코드는 접두어를 붙여 이 enum에 추가합니다. (예: GOAL_NOT_FOUND)
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    // 공통
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "COMMON_400", "요청 값이 올바르지 않습니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "COMMON_401", "로그인이 필요합니다."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "아이디 또는 비밀번호가 올바르지 않습니다."),
    LOGIN_ID_UNAVAILABLE(HttpStatus.CONFLICT, "LOGIN_ID_UNAVAILABLE", "사용할 수 없는 아이디입니다."),
    SIGNUP_LIMIT_REACHED(HttpStatus.TOO_MANY_REQUESTS, "SIGNUP_LIMIT_REACHED", "현재 체험 회원가입 한도에 도달했습니다."),
    SIGNUP_RATE_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "SIGNUP_RATE_LIMIT", "회원가입 요청이 많습니다. 잠시 후 다시 시도해 주세요."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "COMMON_403", "접근 권한이 없습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "COMMON_404", "요청한 대상을 찾을 수 없습니다."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "COMMON_500", "서버 오류가 발생했습니다."),
    TEMPORARILY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "PAYDAY_TEMPORARILY_UNAVAILABLE", "일시적으로 처리할 수 없습니다."),
    // 발표 전용 초대 인증 (#196)
    DEMO_INVITE_INVALID(HttpStatus.UNAUTHORIZED, "DEMO_INVITE_INVALID", "사용할 수 없는 초대입니다. 진행팀에 문의해 주세요."),
    DEMO_INVITE_SESSION_CONFLICT(HttpStatus.CONFLICT, "DEMO_INVITE_SESSION_CONFLICT", "기존 로그인 상태를 확인해 주세요."),
    DEMO_INVITE_RATE_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "DEMO_INVITE_RATE_LIMIT", "접속 요청이 많습니다. 잠시 후 다시 시도해 주세요."),
    ADMIN_RATE_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "ADMIN_RATE_LIMIT", "운영 요청이 많습니다. 잠시 후 다시 시도해 주세요."),
    ADMIN_SSE_UNAVAILABLE(HttpStatus.CONFLICT, "ADMIN_SSE_UNAVAILABLE", "실시간 갱신 연결을 사용할 수 없습니다."),
    ADMIN_SSE_STREAM_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "ADMIN_SSE_STREAM_LIMIT", "실시간 갱신 연결이 가득 찼습니다."),
    ADMIN_BATCH_LIMIT(HttpStatus.CONFLICT, "ADMIN_BATCH_LIMIT", "전체 승인 대상이 100명을 초과했습니다. 100명 이하씩 선택해 월급을 지급해 주세요."),

    // PWA 선택 알림 (#140)
    PUSH_DEVICE_LIMIT_REACHED(HttpStatus.TOO_MANY_REQUESTS, "PUSH_DEVICE_LIMIT_REACHED", "현재 알림 기기 등록 한도에 도달했습니다. 잠시 후 다시 시도해 주세요."),

    // 기관 동의·조회 (#16)
    INVALID_SCOPE(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_SCOPE", "동의 범위 또는 약관 버전을 확인해 주세요."),
    TERMS_DOCUMENT_CHANGED(HttpStatus.CONFLICT, "TERMS_DOCUMENT_CHANGED", "최신 약관을 다시 확인하고 동의해 주세요."),
    CONSENT_REQUIRED(HttpStatus.CONFLICT, "CONSENT_REQUIRED", "세 기관의 현재 유효한 동의가 필요합니다."),
    SYNC_CONFLICT(HttpStatus.CONFLICT, "SYNC_CONFLICT", "최신 조회 상태를 확인하고 다시 요청해 주세요."),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "동일 요청 키를 다른 내용에 사용할 수 없습니다."),
    SETUP_INCOMPLETE(HttpStatus.CONFLICT, "SETUP_INCOMPLETE", "필수 금융정보 조회와 최초 설정을 완료해 주세요."),

    // 최초 설정·정기지출 (API-07~11)
    ACCOUNT_INELIGIBLE(HttpStatus.UNPROCESSABLE_ENTITY, "ACCOUNT_INELIGIBLE", "선택할 수 없는 우리은행 입출금 계좌입니다."),
    INVALID_SCHEDULE(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_SCHEDULE", "정기지출 일정 및 결제 정보를 확인해 주세요."),
    EXPENSE_CONFLICT(HttpStatus.CONFLICT, "EXPENSE_CONFLICT", "기존 금융 일정 또는 실제 납부 증빙을 확인해 주세요."),

    // 거래 분류 (API-10)
    CLASSIFICATION_CONFLICT(HttpStatus.CONFLICT, "CLASSIFICATION_CONFLICT", "현재 거래 상태에서는 분류를 변경할 수 없습니다."),

    // 급여 식별·배분 가능액 (API-12~14)
    EVENT_CONFLICT(HttpStatus.CONFLICT, "EVENT_CONFLICT", "동일 이벤트 ID에 다른 급여 입금 내용이 접수되었습니다."),
    SALARY_ALREADY_PLANNED(HttpStatus.CONFLICT, "SALARY_ALREADY_PLANNED", "이미 이 급여에 적용된 배분안이 있습니다."),
    SALARY_LIMIT_UNCONFIRMED(HttpStatus.CONFLICT, "SALARY_LIMIT_UNCONFIRMED", "급여의 배분 가능액을 아직 확인할 수 없습니다."),
    INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_FUNDS", "선택 금액이 현재 배분 가능액을 초과합니다."),

    // 임시 분석 (API-14~18)
    BELOW_MIN_PRINCIPAL(HttpStatus.BAD_REQUEST, "BELOW_MIN_PRINCIPAL", "최소 배분 금액은 200,000원입니다."),
    EXCEEDS_AVAILABLE(HttpStatus.UNPROCESSABLE_ENTITY, "EXCEEDS_AVAILABLE", "선택 금액이 현재 배분 가능액을 초과합니다."),
    DUPLICATE_PLAN(HttpStatus.CONFLICT, "DUPLICATE_PLAN", "이미 이 급여에 적용된 배분안이 있습니다."),
    INVALID_ANSWER(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_ANSWER", "현재 질문에 허용된 답변을 확인해 주세요."),
    OPINION_REQUEST_LIMIT(HttpStatus.TOO_MANY_REQUESTS, "OPINION_REQUEST_LIMIT", "현재 분석의 새 의견 요청 키 한도에 도달했습니다. 저장된 의견과 배분안은 계속 이용할 수 있습니다."),
    INVALID_OPPONENT(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_OPPONENT", "후보 주인이 아닌 상대 역할을 선택해 주세요."),
    STALE_VERSION(HttpStatus.CONFLICT, "STALE_VERSION", "최신 분석 상태를 확인하고 다시 요청해 주세요."),
    RUN_NOT_AVAILABLE(HttpStatus.NOT_FOUND, "RUN_NOT_AVAILABLE", "유효한 분석 세션을 찾을 수 없습니다. 새로 분석해 주세요."),
    RUN_ALREADY_RUNNING(HttpStatus.CONFLICT, "RUN_ALREADY_RUNNING", "이 분석이 이미 진행 중입니다."),
    RUN_NOT_READY(HttpStatus.CONFLICT, "RUN_NOT_READY", "검증된 분석 후보가 아직 준비되지 않았습니다."),
    INVALID_CANDIDATE(HttpStatus.CONFLICT, "INVALID_CANDIDATE", "현재 분석의 검증된 후보를 선택해 주세요."),
    SELECTION_LOCKED(HttpStatus.CONFLICT, "SELECTION_LOCKED", "수정 비교가 진행 중입니다. 최신 상태를 확인해 주세요."),
    INVALID_EDIT(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_EDIT", "선택 원금, 필수 배정액 및 현재 검증된 금융 조건을 확인해 주세요."),

    // 최종 배분 적용·취소 (#91)
    APPLY_CONFLICT(HttpStatus.CONFLICT, "APPLY_CONFLICT", "선택한 배분안 또는 버전이 변경되었습니다. 최신 상태를 확인해 주세요."),
    PLAN_REAPPLY_BLOCKED(HttpStatus.CONFLICT, "PLAN_REAPPLY_BLOCKED", "이미 이 급여에 적용된 배분안이 있습니다."),
    PLAN_NOT_EXECUTABLE(HttpStatus.CONFLICT, "PLAN_NOT_EXECUTABLE", "현재 금융 조건에서 적용할 수 있는 배분안이 아닙니다."),
    QUOTE_CHANGED(HttpStatus.CONFLICT, "QUOTE_CHANGED", "견적이 변경되었거나 만료되었습니다. 최신 계획 상세에서 다시 확인해 주세요."),
    CHECK_EXPIRED(HttpStatus.CONFLICT, "CHECK_EXPIRED", "실행 확인값이 만료되었거나 이미 사용되었습니다."),
    ALREADY_EXECUTED(HttpStatus.CONFLICT, "ALREADY_EXECUTED", "이미 실행된 항목입니다."),
    EXECUTION_IN_PROGRESS(HttpStatus.CONFLICT, "EXECUTION_IN_PROGRESS", "동일 항목의 기존 실행이 처리 중입니다."),

    // 대시보드·캘린더·이력 (#23)
    INVALID_MONTH(HttpStatus.BAD_REQUEST, "INVALID_MONTH", "조회 월을 YYYY-MM 형식으로 입력해 주세요."),
    INVALID_CURSOR(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "배분 이력 조회 위치를 다시 확인해 주세요."),

    // AI 호출
    AI_DISABLED(HttpStatus.SERVICE_UNAVAILABLE, "AI_DISABLED", "AI 모델이 비활성화되어 있습니다."),
    AI_ACCESS_DENIED(HttpStatus.FORBIDDEN, "AI_ACCESS_DENIED", "실제 AI 사용 권한이 없습니다."),
    AI_BUDGET_EXHAUSTED(HttpStatus.TOO_MANY_REQUESTS, "AI_BUDGET_EXHAUSTED", "현재 발표 AI 사용 한도에 도달했습니다."),
    AI_BUDGET_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "AI_BUDGET_UNAVAILABLE", "발표 AI 사용량을 확인할 수 없습니다."),
    AI_CALL_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "AI_CALL_FAILED", "AI 모델 호출에 실패했습니다."),
    AI_EMPTY_RESPONSE(HttpStatus.BAD_GATEWAY, "AI_EMPTY_RESPONSE", "AI 응답이 비어 있습니다.");

    private final HttpStatus status;
    private final String code;
    private final String message;
}
