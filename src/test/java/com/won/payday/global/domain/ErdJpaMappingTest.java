package com.won.payday.global.domain;

import jakarta.persistence.Column;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Check;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;
import jakarta.persistence.JoinColumn;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ErdJpaMappingTest {
    private static final List<Class<?>> ENTITIES = List.of(
            com.won.payday.member.domain.PaydayUser.class,
            com.won.payday.account.domain.BankAccount.class,
            com.won.payday.payday.domain.PaydaySetting.class,
            com.won.payday.mydata.domain.FinanceSync.class,
            com.won.payday.transaction.domain.BankTransaction.class,
            com.won.payday.expense.domain.ExpenseSchedule.class,
            com.won.payday.transaction.domain.AutoTransfer.class,
            com.won.payday.product.domain.FinancialProduct.class,
            com.won.payday.product.domain.ProductCode.class,
            com.won.payday.product.domain.ProductTerms.class,
            com.won.payday.product.domain.ProductRateOption.class,
            com.won.payday.account.domain.SavingsContract.class,
            com.won.payday.product.domain.SavingsBenefit.class,
            com.won.payday.account.domain.SavingsBenefitProgress.class,
            com.won.payday.account.domain.SavingsDeposit.class,
            com.won.payday.account.domain.Loan.class,
            com.won.payday.account.domain.LoanSchedule.class,
            com.won.payday.account.domain.LoanRepayment.class,
            com.won.payday.account.domain.LoanRepaymentQuote.class,
            com.won.payday.account.domain.Card.class,
            com.won.payday.account.domain.CardBill.class,
            com.won.payday.account.domain.CardUsage.class,
            com.won.payday.account.domain.CardBillLine.class,
            com.won.payday.account.domain.SecuritiesAccount.class,
            com.won.payday.account.domain.SecuritiesHolding.class,
            com.won.payday.account.domain.SecuritiesTransaction.class,
            com.won.payday.expense.domain.PlannedCashflow.class,
            com.won.payday.transaction.domain.TransactionMatch.class,
            com.won.payday.allocation.domain.AllocationPlan.class,
            com.won.payday.allocation.domain.AllocationItem.class,
            com.won.payday.execution.domain.AllocationExecution.class,
            com.won.payday.mydata.domain.FinanceConnection.class,
            com.won.payday.mydata.domain.FinanceAccessRequest.class,
            com.won.payday.notification.domain.PaydayNotification.class,
            com.won.payday.notification.domain.PushDevice.class,
            com.won.payday.notification.domain.PushClient.class,
            com.won.payday.notification.domain.PushDelivery.class,
            com.won.payday.payday.domain.PayrollEventReceipt.class,
            com.won.payday.product.domain.ProductScoreEvidence.class,
            com.won.payday.allocation.domain.AllocationApproval.class,
            com.won.payday.ai.domain.AnalysisSession.class,
            com.won.payday.execution.domain.ExecutionCheck.class,
            com.won.payday.presentation.domain.PresentationState.class
    );

    @Test
    @DisplayName("검토 ERD v2.1 43개 테이블과 670개 컬럼의 JPA 매핑이 일치한다")
    void columnsMatchReferenceDdl() throws Exception {
        String ddl = Files.readString(Path.of("docs/erd/v2.1/schema.sql"));
        Map<String, Class<?>> byTable = new HashMap<>();
        for (Class<?> entity : ENTITIES) {
            assertNotNull(entity.getAnnotation(Entity.class));
            assertTrue(java.lang.reflect.Modifier.isProtected(entity.getDeclaredConstructor().getModifiers()),
                    entity.getSimpleName() + " JPA 기본 생성자는 protected");
            assertNull(byTable.put(entity.getAnnotation(Table.class).name(), entity));
        }
        Matcher tables = Pattern.compile("CREATE TABLE (\\w+) \\(([\\s\\S]*?)\\n\\);").matcher(ddl);
        int tableCount = 0, columnCount = 0, defaultCount = 0;
        while (tables.find()) {
            tableCount++;
            String table = tables.group(1);
            Class<?> entity = byTable.get(table);
            assertNotNull(entity, table);
            Map<String, Field> fields = new HashMap<>();
            Map<String, Field> relationships = new HashMap<>();
            for (Class<?> current = entity; current != Object.class; current = current.getSuperclass()) {
                for (Field f : current.getDeclaredFields()) {
                    Column col = f.getAnnotation(Column.class);
                    if (col != null) assertNull(fields.put(col.name(), f), table + "." + col.name());
                    JoinColumn join = f.getAnnotation(JoinColumn.class);
                    if (join != null) {
                        assertFalse(join.insertable());
                        assertFalse(join.updatable());
                        assertNull(relationships.put(join.name(), f));
                    }
                }
            }
            Set<String> expected = new HashSet<>();
            for (String line : tables.group(2).strip().split("\\R")) {
                String[] parts = line.strip().replaceFirst(",$", "").split(" ", 2);
                String name = parts[0], definition = parts[1];
                expected.add(name); columnCount++;
                Field f = fields.get(name);
                assertNotNull(f, table + "." + name);
                Column col = f.getAnnotation(Column.class);
                boolean required = definition.contains("NOT NULL") || definition.contains("PRIMARY KEY");
                assertEquals(!required, col.nullable(), table + "." + name);
                if (definition.contains(" DEFAULT ") && !definition.contains("IDENTITY")) {
                    ColumnDefault defaultValue = f.getAnnotation(ColumnDefault.class);
                    assertNotNull(defaultValue, table + "." + name + " DB DEFAULT");
                    assertEquals(definition.substring(definition.indexOf(" DEFAULT ") + 9), defaultValue.value());
                    defaultCount++;
                }
                Class<?> type = f.getType();
                if (definition.startsWith("BIGINT")) assertEquals(Long.class, type);
                if (definition.startsWith("INTEGER")) assertEquals(Integer.class, type);
                if (definition.startsWith("SMALLINT")) assertEquals(Short.class, type);
                if (definition.startsWith("UUID")) assertEquals(java.util.UUID.class, type);
                if (name.equals("lock_version")) assertNotNull(f.getAnnotation(jakarta.persistence.Version.class), table + " lock version");
                if (definition.startsWith("BOOLEAN")) assertEquals(Boolean.class, type);
                if (definition.startsWith("NUMERIC")) assertEquals(java.math.BigDecimal.class, type);
                if (definition.startsWith("DATE")) assertEquals(java.time.LocalDate.class, type);
                if (definition.startsWith("TIMESTAMPTZ")) assertEquals(java.time.OffsetDateTime.class, type);
                if (type.isEnum()) assertEquals(EnumType.STRING, f.getAnnotation(Enumerated.class).value());
                Matcher width = Pattern.compile("^(?:VARCHAR|CHAR)\\((\\d+)\\)").matcher(definition);
                if (width.find()) assertEquals(Integer.parseInt(width.group(1)), col.length());
                Matcher numeric = Pattern.compile("^NUMERIC\\((\\d+),(\\d+)\\)").matcher(definition);
                if (numeric.find()) { assertEquals(Integer.parseInt(numeric.group(1)), col.precision()); assertEquals(Integer.parseInt(numeric.group(2)), col.scale()); }
            }
            assertEquals(expected, fields.keySet(), table);
            Matcher fks = Pattern.compile("ALTER TABLE " + table + " ADD FOREIGN KEY \\((\\w+)\\) REFERENCES (\\w+)\\(id\\);").matcher(ddl);
            while (fks.find()) {
                Field relationship = relationships.remove(fks.group(1));
                assertNotNull(relationship, table + "." + fks.group(1));
                assertEquals(byTable.get(fks.group(2)), relationship.getType());
            }
            assertTrue(relationships.isEmpty(), table + " unexpected FK");
        }
        assertEquals(43, tableCount);
        assertEquals(670, columnCount);
        assertEquals(7, defaultCount);
        assertConstraintMappings(ddl, byTable);
    }
    // CHECK 개수만 세지 않고 AND로 묶인 233개 전체 조건을 비교한다.
    private static void assertConstraintMappings(String ddl, Map<String, Class<?>> byTable) {
        var checks = ErdConstraintContract.checks(ddl);
        var uniques = ErdConstraintContract.uniques(ddl);
        assertEquals(233, checks.values().stream().mapToInt(List::size).sum());
        assertEquals(42, checks.size());
        assertEquals(54, uniques.values().stream().mapToInt(Set::size).sum());
        for (var entry : byTable.entrySet()) {
            String table = entry.getKey();
            var conditions = checks.getOrDefault(table, List.of());
            Check check = entry.getValue().getAnnotation(Check.class);
            if (conditions.isEmpty()) {
                assertNull(check, table + " unexpected CHECK");
            } else {
                assertNotNull(check, table + " missing CHECK");
                assertEquals("ck_" + table + "_erd_v21", check.name(), table);
                assertEquals(String.join(" AND ", conditions), check.constraints(), table + " CHECK conditions");
            }
            Set<List<String>> actual = new HashSet<>();
            for (var unique : entry.getValue().getAnnotation(Table.class).uniqueConstraints()) {
                assertTrue(actual.add(List.of(unique.columnNames())), table + " duplicate UNIQUE");
            }
            assertEquals(uniques.getOrDefault(table, Set.of()), actual, table + " UNIQUE columns");
        }
    }
}
