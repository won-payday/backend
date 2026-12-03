package com.won.payday.ai.service;

import com.won.payday.ai.dto.AnalysisRunDtos.Run;
import com.won.payday.ai.dto.AnalysisRunDtos.RunInput;
import java.util.UUID;

public interface AnalysisRunCommands {
    Run start(long owner, UUID id, String key, RunInput input);
}
