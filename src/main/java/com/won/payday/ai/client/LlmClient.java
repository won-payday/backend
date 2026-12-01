package com.won.payday.ai.client;

public interface LlmClient {
    LlmResult generate(String systemPrompt, String userPrompt);
}
