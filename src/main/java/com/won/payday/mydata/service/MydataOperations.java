package com.won.payday.mydata.service;

import com.won.payday.mydata.dto.MydataDtos.Assets;
import com.won.payday.mydata.dto.MydataDtos.Grant;
import com.won.payday.mydata.dto.MydataDtos.GrantResult;
import com.won.payday.mydata.dto.MydataDtos.Receipt;
import com.won.payday.mydata.dto.MydataDtos.Sync;
import com.won.payday.mydata.dto.MydataDtos.SyncInput;

public interface MydataOperations {
    Receipt<GrantResult> grant(long owner, String key, Grant input);

    Receipt<Sync> sync(long owner, String key, SyncInput input);

    Sync getSync(long owner, String id);

    Assets getAssets(long owner);
}
