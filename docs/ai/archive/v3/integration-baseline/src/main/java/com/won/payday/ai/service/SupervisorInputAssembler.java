package com.won.payday.ai.service;

import com.won.payday.ai.dto.AiInputDto;
import com.won.payday.ai.dto.PreparedAnalysisInputs;
import com.won.payday.global.domain.FinanceEnums.AgentType;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 현재 분야별 결과의 형식과 동일 분석 ID/시점/버전을 확인한 뒤 총괄 입력을 조립한다. */
@Service
@RequiredArgsConstructor
public class SupervisorInputAssembler {
    private final AiJsonSchemaValidator validator;

    public AiInputDto prepare(PreparedAnalysisInputs inputs, Map<String, Object> cashflow,
            Map<String, Object> debt, Map<String, Object> savingInvestment) {
        var base = inputs.supervisorBase();
        verify("cashflow-output", base, cashflow);
        verify("debt-output", base, debt);
        verify("saving-investment-output", base, savingInvestment);
        var payload = new LinkedHashMap<>(base);
        payload.put("cashflowResult", cashflow);
        payload.put("debtResult", debt);
        payload.put("savingInvestmentResult", savingInvestment);
        var dto = new AiInputDto(AgentType.SUPERVISOR, payload);
        validator.validate(dto.schemaName(), dto.payload());
        return dto;
    }

    private void verify(String schema, Map<String, Object> base, Map<String, Object> result) {
        if (result == null) throw new BusinessException(ErrorCode.INVALID_INPUT, "전문 AI 응답이 없습니다.");
        validator.validate(schema, result);
        for (String key : java.util.List.of("analysisId", "snapshotId")) {
            if (!Objects.equals(base.get(key), result.get(key))) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "전문 AI 분석 기준이 일치하지 않습니다: " + key);
            }
        }
        if (!java.time.OffsetDateTime.parse((String) base.get("dataAsOf")).toInstant()
                .equals(java.time.OffsetDateTime.parse((String) result.get("dataAsOf")).toInstant())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "전문 AI 데이터 기준시각이 일치하지 않습니다.");
        }
        if (!(result.get("requestRevision") instanceof Number n)
                || n.longValue() != ((Number) base.get("requestRevision")).longValue()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "전문 AI 분석 버전이 일치하지 않습니다.");
        }
        // 결과 내부의 모든 근거 ID/금액/상태 검증 및 최종 승인 판단은 후속 오케스트레이션에서 수행한다.
    }
}


