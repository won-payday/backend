package com.won.payday.expense.service;

import com.won.payday.mydata.service.MockSourceReplay;

/** 고객/도메인 범위 참조. 내부 PK를 그대로 REST에 내보내지 않는다. 조회 시 소유권을 별도 검증한다. */
public final class SetupReferences {
    private SetupReferences() {}
    public static String ref(long owner,String kind,long id) {
        return kind+"_"+MockSourceReplay.sha256("setup-v1:"+owner+":"+kind+":"+id);
    }
}
