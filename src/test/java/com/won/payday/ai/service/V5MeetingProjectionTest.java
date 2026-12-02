package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5ContractGuard;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

class V5MeetingProjectionTest {
    @Test
    @DisplayName("고정 좌석에서 세 번의 소개와 세 쌍의 질문·답변 후 종료한다")
    void finishesAfterNineOrderedTurns() {
        var contract = mock(V5ContractGuard.class);
        var guard = mock(V5WireGuard.class);
        var assembler = new V5RequestAssembler(new V5JsonSchemaValidator(), guard,
                mock(V5InputProjection.class), mock(V5ReservationProjection.class));
        var meeting = new V5MeetingProjection(contract, guard, assembler);
        var scope = new V5RequestAssembler.Scope(1, UUID.randomUUID(), 1, OffsetDateTime.now());
        var seats = List.of("pudding", "wibee", "dooji");
        var keys = List.of("pudding.open", "wibee.open", "dooji.open",
                "wibee.challenge", "dooji.reply", "pudding.challenge",
                "wibee.reply", "dooji.challenge", "pudding.reply");
        var targets = java.util.Arrays.asList(null, null, null, "dooji", "wibee",
                "wibee", "pudding", "pudding", "dooji");
        var references = List.of(0, 0, 0, 3, 4, 2, 6, 1, 8);
        List<Map<String, Object>> history = new ArrayList<>();
        // 후보 검증과 wire 검증은 별도 계약 테스트 대상이며 여기서는 회의 순서만 분리 검증한다.
        for (int i = 0; i < keys.size(); i++) {
            var request = meeting.next(scope, List.of(), seats, history, List.of());
            assertEquals(keys.get(i), request.key());
            assertEquals(targets.get(i), request.payload().get("addressed_to"));
            assertEquals(i + 1, ((Number) request.payload().get("turn_no")).intValue());
            if (references.get(i) == 0) {
                assertNull(request.payload().get("referenced_speech"));
            } else {
                assertEquals(history.get(references.get(i) - 1), request.payload().get("referenced_speech"));
            }
            history.add(Map.of("speaker", request.payload().get("speaker"), "speech_id", "speech-" + (i + 1)));
        }
        assertThrows(IllegalStateException.class, () -> meeting.next(scope, List.of(), seats, history, List.of()));
    }
}
