package com.won.payday.transaction.classify;

import com.won.payday.global.domain.FinanceEnums.TransactionMatchStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionMatchType;

/**
 * 은행 출금 한 건에 대한 연결 제안. targetId는 type이 가리키는 상대 원천 id이고
 * INTERNAL_TRANSFER는 입금 쪽 은행 거래 id다. AMBIGUOUS면 type/targetId는 정렬 순서상 첫 후보(유형 순서, id 순)의 것이다.
 */
public record MatchProposal(long bankTransactionId, TransactionMatchType type, Long targetId, long amount,
                            TransactionMatchStatus status) {}
