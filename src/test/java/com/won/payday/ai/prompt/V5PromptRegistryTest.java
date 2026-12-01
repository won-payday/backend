package com.won.payday.ai.prompt;

import static org.junit.jupiter.api.Assertions.*;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import java.util.Set;
import org.junit.jupiter.api.Test;

class V5PromptRegistryTest {
    private final PromptLoader loader = new PromptLoader();
    private final V5PromptRegistry registry = new V5PromptRegistry(loader, new V5JsonSchemaValidator());

    @Test
    void loadsAllFourteenEntriesInRegisteredOrder() {
        Set<String> expected = Set.of("common.analyze", "common.compare",
                "pudding.prepare", "pudding.open", "pudding.challenge", "pudding.reply",
                "wibee.prepare", "wibee.open", "wibee.challenge", "wibee.reply",
                "dooji.prepare", "dooji.open", "dooji.challenge", "dooji.reply");
        assertEquals(expected, registry.registeredKeys());
        for (String key : expected) {
            String stage = key.substring(key.indexOf('.') + 1);
            var entry = registry.loadForInspection(key);
            assertEquals(String.join("\n\n",
                    loader.load("prompts/personas-v5/team-source/" + key + ".txt"),
                    loader.load("prompts/personas-v5/server-contract/common.txt"),
                    loader.load("prompts/personas-v5/server-contract/" + stage + ".txt")), entry.prompt());
            assertEquals("schemas/ai/v5/wire-" + stage + "-response.schema.json", entry.responseSchema());
            String req = Set.of("open", "challenge", "reply").contains(stage) ? "meeting" : stage;
            assertEquals("schemas/ai/v5/wire-" + req + "-request.schema.json", entry.requestSchema());
        }
        assertThrows(IllegalArgumentException.class, () -> registry.loadForInspection("supervisor"));
    }

    @Test
    void activationRemainsDisabled() {
        assertThrows(IllegalStateException.class, registry::requireActivationAllowed);
    }
}
