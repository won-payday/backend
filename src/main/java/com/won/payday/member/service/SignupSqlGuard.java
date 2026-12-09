package com.won.payday.member.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.time.LocalDate;
import java.math.BigDecimal;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 생성된 SQL의 문법을 허용 목록으로 제한한다. 문자열 리터럴 내부는 명령이 아니다. */
final class SignupSqlGuard {
    private SignupSqlGuard() {}

    private static final Set<String> TABLES = Set.of("finance_sync", "bank_account", "payday_setting",
            "expense_schedule", "card", "savings_contract", "savings_benefit_progress", "auto_transfer",
            "loan", "loan_schedule", "securities_account", "securities_holding", "securities_transaction",
            "bank_transaction", "transaction_match", "loan_repayment", "savings_deposit", "card_bill",
            "card_usage", "card_bill_line", "planned_cashflow", "loan_repayment_quote");
    private static final Set<String> COMMON = Set.of("product_terms", "savings_benefit", "product_score_evidence");
    private static final Set<String> COMMON_FKS = Set.of("product_id", "applied_terms_id", "terms_id", "benefit_id", "score_evidence_id");
    private static final Set<String> KEY_COLUMNS = Set.of("source_account_key", "source_row_key", "external_txn_id",
            "source_key", "destination_account_key", "source_card_key", "source_bill_key", "source_holding_key",
            "occurrence_key", "quote_key");
    private static final String L = "@[0-9]+@";
    private static final String REF = "\\(SELECT id FROM pg_temp\\.signup_seed_ids WHERE k=(" + L + ")\\)";
    private static final Pattern REF_PATTERN = Pattern.compile(REF);
    private static final Pattern VALUE = Pattern.compile("(?:" + L + "(?:::jsonb)?|NULL|TRUE|FALSE|"
            + "-?[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?|" + REF + ")");
    private static final Pattern CUSTOMER = Pattern.compile(
            "WITH inserted AS \\(INSERT INTO public\\.([a-z_]+) \\(([a-z_]+(?:, [a-z_]+)*)\\) VALUES \\((.*)\\)"
            + " RETURNING id\\) INSERT INTO pg_temp\\.signup_seed_ids SELECT (" + L + "), id FROM inserted");
    private static final Pattern PRODUCT = Pattern.compile(
            "INSERT INTO pg_temp\\.signup_seed_ids SELECT (" + L + "), product_id FROM public\\.product_code WHERE "
            + "source_system=" + L + " AND source_institution_code=" + L + " AND source_product_code=" + L + " AND code_kind=" + L);
    private static final Pattern TERM = Pattern.compile(
            "INSERT INTO pg_temp\\.signup_seed_ids SELECT (" + L + "), pt\\.id FROM public\\.product_terms pt WHERE "
            + "pt\\.product_id=" + REF + " AND pt\\.terms_version=" + L);
    private static final Pattern MASTER = Pattern.compile(
            "INSERT INTO pg_temp\\.signup_seed_ids SELECT (" + L + "), id FROM public\\.([a-z_]+) WHERE (.*)");
    private static final Pattern PREDICATE = Pattern.compile("([a-z_]+) IS NOT DISTINCT FROM (.*)");

    static void validate(List<String> master, Map<String, List<String>> plans) {
        Set<String> common = new HashSet<>();
        for (String sql : master) {
            require(sql != null && !sql.contains(SignupCatalog.OWNER_MARKER));
            Masked m = mask(sql);
            var product = PRODUCT.matcher(m.code());
            var term = TERM.matcher(m.code());
            var ordinary = MASTER.matcher(m.code());
            String key;
            if (product.matches()) {
                key = m.key(product.group(1));
                require(key.startsWith("PRODUCT:"));
            } else if (term.matches()) {
                key = m.key(term.group(1));
                require(key.startsWith("TERM:") && common.contains(m.key(term.group(2))));
            } else if (ordinary.matches()) {
                key = m.key(ordinary.group(1));
                require(COMMON.contains(ordinary.group(2)));
                Set<String> columns = new HashSet<>();
                for (String condition : ordinary.group(3).split(" AND ", -1)) {
                    var predicate = PREDICATE.matcher(condition);
                    require(predicate.matches());
                    require(columns.add(predicate.group(1)) && !predicate.group(1).equals("id"));
                    value(m, predicate.group(2), common);
                }
            } else {
                throw invalid();
            }
            require(!SignupCatalog.PERSONAS.contains(key) && !key.matches("P0[1-5]-.*"));
            require(common.add(key));
        }
        for (var entry : plans.entrySet()) {
            String persona = entry.getKey();
            Set<String> available = new HashSet<>(common);
            available.add(persona);
            boolean bank = false;
            for (String sql : entry.getValue()) {
                Masked m = mask(sql);
                var row = CUSTOMER.matcher(m.code());
                require(row.matches());
                String table = row.group(1);
                require(TABLES.contains(table));
                String[] columns = row.group(2).split(", ", -1);
                String[] values = row.group(3).split(", ", -1);
                require(columns.length == values.length && new HashSet<>(List.of(columns)).size() == columns.length);
                boolean owner = false, bankKey = false, ownerLink = false;
                for (int i = 0; i < columns.length; i++) {
                    String col = columns[i], v = values[i];
                    require(!col.equals("id"));
                    String ref = value(m, v, available);
                    if (col.equals("user_id")) {
                        require(persona.equals(ref));
                        owner = true;
                    }
                    boolean fk = col.endsWith("_id") && !col.equals("external_txn_id");
                    if (ref != null) {
                        require(fk && (common.contains(ref) == COMMON_FKS.contains(col)));
                        if (!common.contains(ref)) ownerLink = true;
                    }
                    if (fk) require(v.equals("NULL") || ref != null);
                    if (KEY_COLUMNS.contains(col) && !v.equals("NULL")) {
                        require(v.matches(L));
                        String literal = m.literal(v);
                        require(literal.matches("SG" + SignupCatalog.OWNER_MARKER + "-[A-Za-z0-9:_-]+"));
                        if (col.equals("source_account_key")) bankKey = true;
                    }
                }
                require(ownerLink);
                if (table.equals("bank_account")) {
                    require(owner && bankKey);
                    bank = true;
                }
                require(available.add(m.key(row.group(4))));
            }
            require(bank);
        }
    }

    // Exact column allowlists; fixed, bound INSERT only for synthetic daily masters.
    private static final List<String> TERM_COLUMNS = List.of("product_id", "terms_version",
            "effective_from", "effective_to", "applies_to_existing", "existing_customer_rule",
            "source_document", "source_clause", "verified_at", "verification_status", "rules_json", "source_url");
    private static final List<String> BENEFIT_COLUMNS = List.of("condition_code", "condition_name",
            "condition_type", "threshold_amount", "threshold_count", "minimum_eligible_amount",
            "bonus_rate", "bonus_group_code", "group_bonus_cap", "total_bonus_cap", "performance_period_rule",
            "assessment_date_rule", "bonus_principal_scope", "bonus_interest_period_rule",
            "maturity_required", "verification_status", "source_clause", "terms_id");
    private static final Set<String> DATE_COLUMNS = Set.of("effective_from", "effective_to");
    private static final Set<String> BOOLEAN_COLUMNS = Set.of("applies_to_existing", "maturity_required");
    private static final Set<String> MONEY_COLUMNS = Set.of("threshold_amount", "minimum_eligible_amount");
    private static final Set<String> RATE_COLUMNS = Set.of("bonus_rate", "group_bonus_cap", "total_bonus_cap");

    record MasterInsert(String key, String sql, List<Object> args) {
        @Override public String toString() { return "MasterInsert[REDACTED]"; }
    }
    record RollingMasters(Map<String, MasterInsert> byLookup, Map<String, Integer> benefitCounts) {
        @Override public String toString() { return "RollingMasters[REDACTED]"; }
    }

    /** 승인된 pack의 기존 조회문에서 합성 약정 INSERT만 바인딩 방식으로 구성한다. */
    static RollingMasters rollingMasters(SignupCatalog.Catalog catalog) {
        require(!catalog.approved() && catalog.version().equals("rolling-signup-review-" + catalog.date()));
        return syntheticMasters(catalog,"-ROLLING-V1-");
    }

    /** 별도 운영자 검토 자료에만 허용. 일반 공개 가입 및 rolling master와 버전을 분리한다. */
    static RollingMasters preCreditMasters(SignupCatalog.Catalog catalog) {
        require(!catalog.approved() && catalog.version().equals("2026-12-demo-date-" + catalog.date() + "-pre-credit-p02"));
        return syntheticMasters(catalog,"-PRECREDIT-V1-");
    }

    static RollingMasters studentPreCreditMasters(SignupCatalog.Catalog catalog) {
        require(!catalog.approved() && catalog.version().equals("2026-12-demo-date-" + catalog.date() + "-pre-credit-p01"));
        return syntheticMasters(catalog,"-PRECREDIT-V1-");
    }

    static RollingMasters judgePreCreditMasters(SignupCatalog.Catalog catalog,String persona) {
        require(List.of("P01","P02","P03","P04").contains(persona) && !catalog.approved()
                && catalog.version().equals("2026-12-demo-date-" + catalog.date() + "-pre-credit-" + persona.toLowerCase(java.util.Locale.ROOT)));
        return syntheticMasters(catalog,"-PRECREDIT-V1-");
    }

    private static RollingMasters syntheticMasters(SignupCatalog.Catalog catalog,String versionKind) {
        String suffix = versionKind + LocalDate.parse(catalog.date()).toString().replace("-", "");
        Map<String, MasterInsert> inserts = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        Set<String> versions = new HashSet<>();
        for (String sql : catalog.master()) {
            Masked m = mask(sql);
            var row = MASTER.matcher(m.code());
            if (!row.matches()) continue;
            String table = row.group(2);
            if (!table.equals("product_terms") && !table.equals("savings_benefit")) continue;
            String key = m.key(row.group(1));
            Map<String, String> predicates = new LinkedHashMap<>();
            for (String condition : row.group(3).split(" AND ", -1)) {
                var predicate = PREDICATE.matcher(condition);
                require(predicate.matches() && predicates.putIfAbsent(predicate.group(1), predicate.group(2)) == null);
            }
            boolean term = table.equals("product_terms");
            List<String> columns = term ? TERM_COLUMNS : BENEFIT_COLUMNS;
            require(predicates.keySet().equals(Set.copyOf(columns)));
            require("UNKNOWN".equals(m.literal(predicates.get("verification_status"))));
            if (term) {
                String version = m.literal(predicates.get("terms_version"));
                String product = reference(m, predicates.get("product_id"));
                require(product.startsWith("PRODUCT:") && version.matches("MOCK-CONTRACT-[A-Z0-9-]{1,39}" + versionKind + "[0-9]{8}")
                        && version.length() <= 64 && version.endsWith(suffix)
                        && key.equals(product.substring("PRODUCT:".length()) + ":" + version.substring(0, version.length() - suffix.length()))
                        && versions.add(product + ":" + version));
                require("NULL".equals(predicates.get("source_url")) && "NULL".equals(predicates.get("verified_at"))
                        && "NULL".equals(predicates.get("effective_to"))
                        && "NULL".equals(predicates.get("applies_to_existing")));
                String json = jsonLiteral(m, predicates.get("rules_json"));
                var rules = JsonMapper.builder().build().readTree(json);
                require(rules.isObject() && "MOCK_CONTRACT".equals(rules.path("source").asText())
                        && product.substring("PRODUCT:".length()).equals(rules.path("publicProductKey").asText()));
                require(counts.putIfAbsent(key, 0) == null);
            } else {
                String linked = reference(m, predicates.get("terms_id"));
                String condition = m.literal(predicates.get("condition_code"));
                require(counts.containsKey(linked) && condition.matches("[A-Z0-9_]{1,64}")
                        && key.equals(linked + ":" + condition));
                counts.compute(linked, (k, n) -> n + 1);
            }
            List<Object> args = new ArrayList<>();
            List<String> placeholders = new ArrayList<>();
            for (String column : columns) {
                String v = predicates.get(column);
                if (v.equals("NULL")) {
                    placeholders.add("NULL");
                } else if (column.equals("product_id") || column.equals("terms_id")) {
                    args.add(reference(m, v));
                    placeholders.add("(SELECT id FROM pg_temp.signup_seed_ids WHERE k=?)");
                } else if (column.equals("rules_json")) {
                    args.add(jsonLiteral(m, v)); placeholders.add("?::jsonb");
                } else if (DATE_COLUMNS.contains(column)) {
                    args.add(LocalDate.parse(m.literal(v))); placeholders.add("?");
                } else if (BOOLEAN_COLUMNS.contains(column)) {
                    require(v.equals("TRUE") || v.equals("FALSE"));
                    args.add(v.equals("TRUE")); placeholders.add("?");
                } else if (MONEY_COLUMNS.contains(column)) {
                    args.add(Long.parseLong(v)); placeholders.add("?");
                } else if (column.equals("threshold_count")) {
                    args.add(Integer.parseInt(v)); placeholders.add("?");
                } else if (RATE_COLUMNS.contains(column)) {
                    args.add(new BigDecimal(v)); placeholders.add("?");
                } else {
                    args.add(m.literal(v)); placeholders.add("?");
                }
            }
            String conflict = term ? "product_id, terms_version" : "terms_id, condition_code";
            String insert = "INSERT INTO public." + table + " (" + String.join(", ", columns) + ") VALUES ("
                    + String.join(", ", placeholders) + ") ON CONFLICT (" + conflict + ") DO NOTHING";
            require(inserts.putIfAbsent(sql, new MasterInsert(key, insert, List.copyOf(args))) == null);
        }
        require(counts.size() == 4 && counts.values().stream().mapToInt(Integer::intValue).sum() == 4
                && inserts.size() == 8 && counts.values().stream().allMatch(n -> n == 0 || n == 2));
        return new RollingMasters(Map.copyOf(inserts), Map.copyOf(counts));
    }

    private static String reference(Masked m, String token) {
        var ref = REF_PATTERN.matcher(token);
        require(ref.matches());
        return m.key(ref.group(1));
    }
    private static String jsonLiteral(Masked m, String token) {
        require(token.endsWith("::jsonb"));
        return m.literal(token.substring(0, token.length() - "::jsonb".length()));
    }

    private static String value(Masked m, String v, Set<String> available) {
        require(VALUE.matcher(v).matches());
        var ref = REF_PATTERN.matcher(v);
        if (!ref.matches()) return null;
        String key = m.key(ref.group(1));
        require(available.contains(key));
        return key;
    }

    /**
     * SQL 표준 작은따옴표(두 번 쓰면 이스케이프)만 허용한다. 마지막 종결자 하나만 제거한다.
     * 리터럴 안의 설명용 세미콜론·키워드는 유지하되 바깥의 주석/추가 문장/달러 인용/임의 식을 금지한다.
     * 실제 실행 트랜잭션도 standard_conforming_strings=on으로 고정한다.
     */
    private static Masked mask(String sql) {
        require(sql != null && sql.length() <= 100_000 && sql.endsWith(";"));
        StringBuilder code = new StringBuilder();
        List<String> literals = new ArrayList<>();
        int end = sql.length() - 1;
        for (int i = 0; i < end;) {
            char c = sql.charAt(i++);
            if (c == '\'') {
                StringBuilder literal = new StringBuilder();
                boolean closed = false;
                while (i < end) {
                    char ch = sql.charAt(i++);
                    if (ch == '\'') {
                        if (i < end && sql.charAt(i) == '\'') {
                            literal.append('\'');
                            i++;
                        } else {
                            closed = true;
                            break;
                        }
                    } else {
                        require(ch != '\0');
                        literal.append(ch);
                    }
                }
                require(closed);
                code.append('@').append(literals.size()).append('@');
                literals.add(literal.toString());
            } else {
                require(c < 128 && c != '@' && c != ';' && c != '\n' && c != '\r' && c != '\0'
                        && c != '\\' && c != '$' && c != '"');
                code.append(c);
            }
        }
        String text = code.toString();
        require(!text.contains("--") && !text.contains("/*") && !text.contains("*/"));
        require(!Pattern.compile("\\b(?:DELETE|UPDATE|DROP|TRUNCATE|ALTER|GRANT|REVOKE|COPY|EXECUTE|CALL)\\b",
                Pattern.CASE_INSENSITIVE).matcher(text).find());
        return new Masked(text, literals);
    }

    private record Masked(String code, List<String> literals) {
        String literal(String token) {
            require(token.matches(L));
            return literals.get(Integer.parseInt(token.substring(1, token.length() - 1)));
        }
        String key(String token) {
            String k = literal(token);
            require(k.matches("[A-Za-z0-9:_-]{1,256}") && !k.contains(SignupCatalog.OWNER_MARKER));
            return k;
        }
    }
    private static void require(boolean valid) { if (!valid) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("회원가입 SQL 허용 문법 불일치"); }
}
