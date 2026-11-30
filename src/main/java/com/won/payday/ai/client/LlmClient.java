package com.won.payday.ai.client;

public interface LlmClient {
    String generate(String systemPrompt, String userPrompt);
}
