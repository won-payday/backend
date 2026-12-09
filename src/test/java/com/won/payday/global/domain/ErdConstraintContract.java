package com.won.payday.global.domain;

import java.util.*;
import java.util.regex.*;

/** 리뷰용 DDL에서 CHECK 조건과 고유 키의 독립 기준을 읽는다. */
final class ErdConstraintContract {
    private ErdConstraintContract() {}

    static Map<String, List<String>> checks(String ddl) {
        Map<String, List<String>> result = new TreeMap<>();
        Matcher matcher = Pattern.compile("(?m)^ALTER TABLE (\\w+) ADD CHECK (\\(.*\\));$").matcher(ddl);
        while (matcher.find()) result.computeIfAbsent(matcher.group(1), ignored -> new ArrayList<>()).add(matcher.group(2));
        return result;
    }

    static Map<String, Set<List<String>>> uniques(String ddl) {
        Map<String, Set<List<String>>> result = new TreeMap<>();
        Matcher matcher = Pattern.compile("(?m)^ALTER TABLE (\\w+) ADD UNIQUE \\(([^)]+)\\);$").matcher(ddl);
        while (matcher.find()) {
            List<String> columns = Arrays.stream(matcher.group(2).split(",")).map(String::strip).toList();
            if (!result.computeIfAbsent(matcher.group(1), ignored -> new HashSet<>()).add(columns)) {
                throw new IllegalArgumentException("중복된 ERD UNIQUE: " + matcher.group(1) + columns);
            }
        }
        return result;
    }
}
