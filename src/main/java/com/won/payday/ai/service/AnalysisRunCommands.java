package com.won.payday.ai.service;

import com.won.payday.ai.dto.AnalysisRunDtos.Run;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput;
import com.won.payday.ai.dto.AnalysisRunDtos.RunInput;
import com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput;
import com.won.payday.ai.dto.AnalysisRunDtos.OpinionAccepted;
import java.util.UUID;

public interface AnalysisRunCommands {
    Run start(long owner, UUID id, String key, RunInput input);
    Run answer(long owner, UUID id, String questionId, String key, AnswerInput input);
    OpinionAccepted opinion(long owner, UUID id, String key, OpinionInput input);
}
