package com.won.payday.ai.service;

import com.won.payday.ai.dto.AnalysisRunDtos.Run;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput;
import com.won.payday.ai.dto.AnalysisRunDtos.RunInput;
import java.util.UUID;
import com.won.payday.ai.dto.AnalysisRunDtos.EditInput;

public interface AnalysisRunCommands {
    Run start(long owner, UUID id, String key, RunInput input);
    Run answer(long owner, UUID id, String questionId, String key, AnswerInput input);
    Run revise(long owner, UUID id, String key, EditInput input);
}
