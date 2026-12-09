package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;
import static org.junit.jupiter.api.Assertions.*;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import java.math.BigInteger;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** JSON 정수 타입 및 역할별 계산 ID 결합의 형식 회귀. 독립 금융 기대값이 아니다. */
class DoojiReductionQuestionTest {
    private final V5JsonSchemaValidator schema=new V5JsonSchemaValidator();

    @Test
    @DisplayName("JSON 역직렬화된 공통 계산과 같은 필수 납입 선계산은 중복 없이 결합한다")
    void mergesSharedCalculationAcrossNumericRepresentations() {
        var javaRow=row("calculation_id","calc-shared","request_id","req-shared",
                "amount_krw",300L,"context",row("revision",1L,"next_payday",29),
                "effects",List.of(row("amount_krw",0L)));
        var decoded=schema.readObject(schema.writeJson(javaRow));
        assertInstanceOf(BigInteger.class,decoded.get("amount_krw"));
        assertNotEquals(decoded,javaRow);
        var distinct=row("calculation_id","calc-local","request_id","req-local","amount_krw",200L);
        var common=List.of(decoded);
        var local=List.of(javaRow,distinct);
        var merged=DoojiReductionQuestion.mergeCalculations(common,local);
        assertEquals(2,merged.size());
        assertEquals(decoded,merged.getFirst());
        assertEquals(schema.readObject(schema.writeJson(distinct)),merged.getLast());
        assertEquals(1,common.size());
        assertEquals(2,local.size());
        assertEquals(300L,javaRow.get("amount_krw"));
    }

    @Test
    @DisplayName("같은 계산 ID의 금액·조건 변경 또는 다른 계산의 요청 ID 중복은 거절한다")
    void rejectsActualCalculationOrRequestIdCollision() {
        var common=List.of(row("calculation_id","calc-shared","request_id","req-shared",
                "amount_krw",300L,"conditions",List.of("유지")));
        assertThrows(IllegalStateException.class,()->DoojiReductionQuestion.mergeCalculations(common,
                List.of(row("calculation_id","calc-shared","request_id","req-shared",
                        "amount_krw",301L,"conditions",List.of("유지")))));
        assertThrows(IllegalStateException.class,()->DoojiReductionQuestion.mergeCalculations(common,
                List.of(row("calculation_id","calc-shared","request_id","req-shared",
                        "amount_krw",300L,"conditions",List.of("절감")))));
        assertThrows(IllegalStateException.class,()->DoojiReductionQuestion.mergeCalculations(common,
                List.of(row("calculation_id","calc-other","request_id","req-shared",
                        "amount_krw",300L,"conditions",List.of("유지")))));
    }
}
