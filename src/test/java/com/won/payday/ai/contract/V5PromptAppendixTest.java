package com.won.payday.ai.contract;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class V5PromptAppendixTest {
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();

    @Test
    void allRegisteredStagesIncludeExactOutputSchema() throws Exception {
        var registry = schema.readObject(resource("prompts/personas-v5/registry.json"));
        assertEquals(Boolean.FALSE,registry.get("activation_allowed"));
        var entries = object(registry.get("entries"));
        assertEquals(14,entries.size());
        Set<String> stages = new HashSet<>();
        for (var entry : entries.entrySet()) {
            var metadata = object(entry.getValue());
            String stage = (String)metadata.get("stage");
            stages.add(stage);
            List<?> paths = (List<?>) metadata.get("prompt_files");
            assertEquals(List.of("prompts/personas-v5/team-source/" + entry.getKey() + ".txt",
                    "prompts/personas-v5/server-contract/common.txt",
                    "prompts/personas-v5/server-contract/" + stage + ".txt"),paths);
            for (Object path : paths) assertFalse(resource((String)path).isBlank());
            assertEquals("schemas/ai/v5/wire-" + stage + "-response.schema.json",metadata.get("response_schema"));
            String appendix = resource((String)paths.get(2));
            String marker = "OUTPUT_SCHEMA_JSON:\n";
            int offset = appendix.indexOf(marker);
            assertTrue(offset >= 0);
            var actual = schema.readObject(appendix.substring(offset+marker.length()));
            assertEquals(schema.expandedSchema("wire-"+stage+"-response"),actual,entry.getKey());
            assertFalse(schema.writeJson(actual).contains("\"$ref\""));
            assertFalse(resource((String)metadata.get("request_schema")).isBlank());
        }
        assertEquals(Set.of("analyze","prepare","open","challenge","reply","compare"),stages);
    }

    private String resource(String path) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/"+path)) {
            assertNotNull(in,path);
            return new String(in.readAllBytes(),StandardCharsets.UTF_8);
        }
    }
    @SuppressWarnings("unchecked")
    private Map<String,Object> object(Object value) { return (Map<String,Object>)value; }
}
