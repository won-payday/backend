package com.won.payday.global.validation;

import java.util.Map;
import java.util.Set;

public final class RequestFields {
    private RequestFields() {}

    public static boolean exactly(Map<?, ?> fields, Set<String> required) {
        return fields != null && fields.keySet().equals(required);
    }

    public static boolean allowed(Map<?, ?> fields, Set<String> required, Set<String> allowed) {
        return fields != null && fields.keySet().containsAll(required) && allowed.containsAll(fields.keySet());
    }
}
