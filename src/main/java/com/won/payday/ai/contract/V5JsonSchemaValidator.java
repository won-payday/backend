package com.won.payday.ai.contract;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 등록된 AI 계약의 구조를 검증한다. v5에 등록된 JSON Schema 키워드만 지원하고 나머지는 거절한다.
 * 공식 Draft 2020-12 범용 검증기나 금융 계산 검증기를 대신하지 않는다.
 */
@Component
public class V5JsonSchemaValidator {
    private static final Set<String> KEYWORDS = Set.of(
            "$schema", "$id", "$ref", "title", "description", "type", "properties",
            "required", "additionalProperties", "minLength", "maxLength", "pattern",
            "minimum", "maximum", "enum", "format", "anyOf", "oneOf", "allOf", "if", "then", "else", "const", "items", "minItems", "maxItems", "uniqueItems");
    private static final Pattern NAME = Pattern.compile("(?:internal/)?[a-z][a-z-]*");
    private final JsonMapper mapper = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private final Map<String, Map<String, Object>> schemas = new ConcurrentHashMap<>();

    public String writeJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "AI JSON 생성에 실패했습니다.");
        }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> readObject(String json) {
        try {
            var value = (Map<String, Object>) mapper.readValue(json, Map.class);
            if (value == null) throw new IllegalArgumentException();
            return value;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "JSON 객체를 읽을 수 없습니다.");
        }
    }

    public void validate(String name, Map<String, Object> value) {
        try {
            check(schema(name), value, "$", 0, name);
        } catch (Violation e) {
            // 입력 값 자체는 오류에 포함하지 않는다.
            throw new ContractViolation(e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> schema(String name) {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IllegalStateException("허용되지 않는 AI 스키마 이름입니다.");
        }
        return schemas.computeIfAbsent(name, n -> {
            try (InputStream in = getClass().getResourceAsStream("/schemas/ai/v5/" + n + ".schema.json")) {
                if (in == null) throw new IllegalStateException("AI 스키마 파일이 없습니다: " + n);
                return (Map<String, Object>) mapper.readValue(in, Map.class);
            } catch (Exception e) {
                throw new IllegalStateException("AI 스키마를 읽을 수 없습니다: " + n);
            }
        });
    }

    @SuppressWarnings("unchecked")
    private void check(Map<String, Object> rule, Object value, String path, int depth, String currentName) {
        if (depth > 80 || !KEYWORDS.containsAll(rule.keySet())) {
            throw new IllegalStateException("지원하지 않는 AI 스키마 구조입니다.");
        }
        if (rule.containsKey("additionalProperties") && !(rule.get("additionalProperties") instanceof Boolean)) {
            throw new IllegalStateException("지원하지 않는 additionalProperties 스키마입니다.");
        }
        if (rule.get("$ref") instanceof String ref) {
            String resolved = resolveRef(currentName, ref);
            check(schema(resolved), value, path, depth + 1, resolved);
        }
        if (rule.get("allOf") instanceof List<?> conjuncts) {
            for (Object conjunct : conjuncts) {
                check((Map<String, Object>) conjunct, value, path, depth + 1, currentName);
            }
        }
        if (rule.get("if") instanceof Map<?, ?> condition) {
            boolean matched;
            try {
                check((Map<String, Object>) condition, value, path, depth + 1, currentName);
                matched = true;
            } catch (Violation ignored) {
                matched = false;
            }
            if (rule.get(matched ? "then" : "else") instanceof Map<?, ?> branch) {
                check((Map<String, Object>) branch, value, path, depth + 1, currentName);
            }
        }
        for (String union : List.of("anyOf", "oneOf")) {
            if (rule.get(union) instanceof List<?> variants) {
                int count = 0;
                for (Object variant : variants) {
                    try {
                        check((Map<String, Object>) variant, value, path, depth + 1, currentName);
                        count++;
                    } catch (Violation ignored) {
                        // 다른 대안 형식을 검사한다.
                    }
                }
                if (count == 0 || "oneOf".equals(union) && count != 1) fail(path, union);
            }
        }
        if (rule.containsKey("const") && !equal(rule.get("const"), value)) fail(path, "const");
        if (rule.get("enum") instanceof List<?> options
                && options.stream().noneMatch(v -> equal(v, value))) fail(path, "enum");
        if (rule.get("type") instanceof String type) {
            boolean valid = switch (type) {
                case "null" -> value == null;
                case "object" -> value instanceof Map<?, ?>;
                case "array" -> value instanceof List<?>;
                case "string" -> value instanceof String;
                case "boolean" -> value instanceof Boolean;
                case "integer" -> value instanceof Number n && decimal(n).stripTrailingZeros().scale() <= 0;
                case "number" -> value instanceof Number;
                default -> throw new IllegalStateException("지원하지 않는 스키마 타입입니다.");
            };
            if (!valid) fail(path, "type");
        }
        if (value instanceof Map<?, ?> obj) {
            var props = (Map<String, Object>) rule.getOrDefault("properties", Map.of());
            if (rule.get("required") instanceof List<?> required) {
                for (Object key : required) if (!obj.containsKey(key)) fail(path + "." + key, "required");
            }
            if (Boolean.FALSE.equals(rule.get("additionalProperties")) && !props.keySet().containsAll(obj.keySet())) {
                fail(path, "additionalProperties");
            }
            for (var entry : props.entrySet()) {
                if (obj.containsKey(entry.getKey())) {
                    check((Map<String, Object>) entry.getValue(), obj.get(entry.getKey()),
                            path + "." + entry.getKey(), depth + 1, currentName);
                }
            }
        }
        if (value instanceof List<?> arr) {
            if (rule.get("minItems") instanceof Number min && arr.size() < min.intValue()) fail(path, "minItems");
            if (Boolean.TRUE.equals(rule.get("uniqueItems"))) {
                for (int i = 0; i < arr.size(); i++) {
                    for (int j = i + 1; j < arr.size(); j++) {
                        if (equal(arr.get(i), arr.get(j))) fail(path, "uniqueItems");
                    }
                }
            }
            if (rule.get("maxItems") instanceof Number n && arr.size() > n.intValue()) fail(path, "maxItems");
            if (rule.get("items") instanceof Map<?, ?> itemRule) {
                for (int i = 0; i < arr.size(); i++) {
                    check((Map<String, Object>) itemRule, arr.get(i), path + "[" + i + "]", depth + 1, currentName);
                }
            }
        }
        if (value instanceof Number n) {
            if (rule.get("minimum") instanceof Number min && decimal(n).compareTo(decimal(min)) < 0) fail(path, "minimum");
            if (rule.get("maximum") instanceof Number max && decimal(n).compareTo(decimal(max)) > 0) fail(path, "maximum");
        }
        if (value instanceof String s) {
            int length = s.codePointCount(0, s.length());
            if (rule.get("minLength") instanceof Number min && length < min.intValue()) fail(path, "minLength");
            if (rule.get("maxLength") instanceof Number max && length > max.intValue()) fail(path, "maxLength");
            if (rule.get("pattern") instanceof String regex && !Pattern.compile(regex).matcher(s).find()) fail(path, "pattern");
            if (rule.get("format") instanceof String format) {
                try {
                    switch (format) {
                        case "date" -> LocalDate.parse(s);
                        case "date-time" -> OffsetDateTime.parse(s);
                        default -> throw new IllegalStateException("지원하지 않는 스키마 형식입니다.");
                    }
                } catch (java.time.DateTimeException e) {
                    fail(path, format);
                }
            }
        }
    }

    private static String resolveRef(String currentName, String ref) {
        String suffix = ".schema.json";
        if (!ref.endsWith(suffix)) throw new IllegalStateException("외부 스키마 참조 금지");
        String resolved = ref.substring(0, ref.length() - suffix.length());
        if (!NAME.matcher(resolved).matches()) throw new IllegalStateException("허용되지 않는 스키마 참조");
        if (currentName.startsWith("internal/") && !resolved.contains("/")) resolved = "internal/" + resolved;
        return resolved;
    }

    /** 부록에 첨부하는 응답 스키마가 실제 검증 파일과 일치하는지 검사하는 용도. */
    Map<String,Object> expandedSchema(String name) {
        return expandObject(schema(name),name,Set.of(name));
    }

    private Map<String,Object> expandObject(Map<String,Object> node,String currentName,Set<String> ancestors) {
        if (node.get("$ref") instanceof String ref) {
            String resolved = resolveRef(currentName,ref);
            if (ancestors.contains(resolved)) throw new IllegalStateException("순환 스키마 참조");
            Set<String> next = new HashSet<>(ancestors);
            next.add(resolved);
            Map<String,Object> expanded = expandObject(schema(resolved),resolved,next);
            Map<String,Object> siblings = new LinkedHashMap<>(node);
            siblings.remove("$ref");
            return siblings.isEmpty() ? expanded : Map.of("allOf",List.of(expanded,expandObject(siblings,currentName,ancestors)));
        }
        Map<String,Object> result = new LinkedHashMap<>();
        node.forEach((k,value) -> {
            if (!Set.of("$schema","$id").contains(k)) result.put(k,expandNode(value,currentName,ancestors));
        });
        return result;
    }
    @SuppressWarnings("unchecked")
    private Object expandNode(Object node,String currentName,Set<String> ancestors) {
        if (node instanceof Map<?,?> m) return expandObject((Map<String,Object>)m,currentName,ancestors);
        if (node instanceof List<?> list) return list.stream().map(x -> expandNode(x,currentName,ancestors)).toList();
        return node;
    }

    private static boolean equal(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) return decimal(x).compareTo(decimal(y)) == 0;
        if (a instanceof Map<?, ?> x && b instanceof Map<?, ?> y) {
            return x.keySet().equals(y.keySet()) && x.entrySet().stream().allMatch(e -> equal(e.getValue(), y.get(e.getKey())));
        }
        if (a instanceof List<?> x && b instanceof List<?> y) {
            if (x.size() != y.size()) return false;
            for (int i = 0; i < x.size(); i++) if (!equal(x.get(i), y.get(i))) return false;
            return true;
        }
        return Objects.equals(a, b);
    }

    private static BigDecimal decimal(Number n) { return new BigDecimal(n.toString()); }
    private static void fail(String path, String rule) { throw new Violation(path + " (" + rule + ")"); }
    /** 안전한 오류 분류 전용. 기존 INVALID_INPUT 계약을 유지한다. */
    public static final class ContractViolation extends BusinessException {
        private ContractViolation(String detail) {
            super(ErrorCode.INVALID_INPUT, "AI JSON 계약 위반: " + detail);
        }
    }

    private static final class Violation extends RuntimeException {
        private Violation(String message) { super(message); }
    }
}


