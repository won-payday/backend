package com.won.paydayops;

import com.won.payday.global.config.JpaConfig;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.service.DemoAccountBatch;
import com.won.payday.member.service.DemoPreCreditCatalog;
import java.nio.file.Path;
import com.won.payday.member.service.RollingSignupPack;
import com.won.payday.member.service.SignupProvisioner;
import com.won.payday.mydata.repository.FinanceSyncRepository;
import com.won.payday.mydata.service.MockMydataPolicy;
import com.won.payday.mydata.service.MockSourceReplay;
import jakarta.persistence.EntityManagerFactory;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

/** 기본 WAS의 컴포넌트 스캔 밖에 둔 운영자 CLI. 웹/AI/자동 DDL을 기동하지 않는다. */
public final class DemoAccountCli {
    private static final Pattern URL = Pattern.compile(
            "jdbc:postgresql://(?:127\\.0\\.0\\.1|localhost):([0-9]{1,5})/([a-z][a-z0-9_]{0,62})");

    private DemoAccountCli() {}

    public static void main(String[] args) {
        // 지원되는 진입점은 별도 로그 설정을 적용하는 prepareDemoAccounts task뿐이다.
        if (args.length != 0 || !"logback-demo-accounts.xml".equals(System.getProperty("logback.configurationFile"))) {
            System.err.println("DEMO_ACCOUNT_CONFIG_REQUIRED: use prepareDemoAccounts");
            System.exit(2);
            return;
        }
        try {
            var env = System.getenv();
            String url = required(env, "PAYDAY_DEMO_DB_URL");
            var matcher = URL.matcher(url);
            if (!matcher.matches() || Integer.parseInt(matcher.group(1)) < 1
                    || Integer.parseInt(matcher.group(1)) > 65535) throw invalid();
            String database = required(env, "PAYDAY_DEMO_DB_NAME");
            if (!database.equals(matcher.group(2))) throw invalid();
            String date = required(env, "PAYDAY_DEMO_DATE");
            String batch = required(env, "PAYDAY_DEMO_BATCH");
            String personas = required(env, "PAYDAY_DEMO_PERSONAS");
            int limit = Integer.parseInt(required(env, "PAYDAY_DEMO_TOTAL_LIMIT"));
            var plan = new DemoAccountBatch.Plan(database, LocalDate.parse(date), batch,
                    List.of(personas.split(",", -1)), limit);
            if (!(date + "|" + personas).equals(required(env, "PAYDAY_DEMO_PLAN_APPROVED"))
                    || !(url + "|" + date + "|" + batch + "|" + personas + "|" + limit)
                            .equals(required(env, "PAYDAY_DEMO_APPLY_CONFIRM"))) throw invalid();

            String mode=env.getOrDefault("PAYDAY_DEMO_MODE","ROLLING");
            DemoPreCreditCatalog preCredit=null;
            if("PRE_CREDIT".equals(mode)) {
                String digest=required(env,"PAYDAY_DEMO_PRE_CREDIT_SHA256");
                if(!(url+"|"+date+"|"+batch+"|"+personas+"|"+limit+"|PRE_CREDIT|"+digest)
                        .equals(required(env,"PAYDAY_DEMO_PRE_CREDIT_CONFIRM")))throw invalid();
                preCredit=DemoPreCreditCatalog.read(Path.of(required(env,"PAYDAY_DEMO_PRE_CREDIT_CATALOG")),digest,plan.date());
            } else if(!"ROLLING".equals(mode)
                    ||env.containsKey("PAYDAY_DEMO_PRE_CREDIT_CATALOG")||env.containsKey("PAYDAY_DEMO_PRE_CREDIT_SHA256")
                    ||env.containsKey("PAYDAY_DEMO_PRE_CREDIT_CONFIRM"))throw invalid();

            String terms = required(env, "PAYDAY_DEMO_MYDATA_TERMS_VERSION");
            long validity = Long.parseLong(required(env, "PAYDAY_DEMO_MYDATA_CONSENT_VALIDITY_SECONDS"));
            if (terms.length() > 128 || validity <= 0 || validity > 31_536_000L) throw invalid();
            var dataSource = new DriverManagerDataSource(url,
                    required(env, "PAYDAY_DEMO_DB_USERNAME"), required(env, "PAYDAY_DEMO_DB_PASSWORD"));
            try (var context = open(dataSource)) {
                var jdbc = context.getBean(JdbcTemplate.class);
                var replay = new MockSourceReplay(context.getBean(FinanceSyncRepository.class), jdbc);
                var policy = new MockMydataPolicy(true, terms, validity, jdbc);
                var provisioner = new SignupProvisioner(jdbc, replay, policy);
                var pack = new RollingSignupPack(preCredit==null, context);
                int created = new DemoAccountBatch(jdbc, provisioner, pack, new PasswordVerifier(),
                        context.getBean(JpaTransactionManager.class)).prepare(plan,preCredit);
                System.out.println("DEMO_ACCOUNT_BATCH_COMMITTED slots=" + created);
            }
        } catch (BusinessException rejected) {
            System.err.println("DEMO_ACCOUNT_BATCH_REJECTED code=" + rejected.getErrorCode().name());
            System.exit(1);
        } catch (RuntimeException failure) {
            // 예외 메시지·접속 정보·SQL·해시를 출력하지 않는다. 결과 유실 시 읽기 전용 확인 필요.
            System.err.println("DEMO_ACCOUNT_BATCH_FAILED: check configuration and database read-only before retry");
            System.exit(1);
        }
    }

    private static String required(Map<String, String> env, String name) {
        String value = env.get(name);
        if (value == null || value.isBlank()) throw invalid();
        return value;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("시연 운영 확인값 불일치");
    }

    /** 격리 PostgreSQL 테스트도 실제 CLI의 JPA/JDBC 트랜잭션 구성을 사용한다. */
    public static AnnotationConfigApplicationContext open(DataSource source) {
        var context = new AnnotationConfigApplicationContext();
        try {
            context.registerBean(DataSource.class, () -> source);
            context.register(DatabaseConfig.class);
            context.refresh();
            return context;
        } catch (RuntimeException failure) {
            context.close();
            throw failure;
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableJpaRepositories(basePackageClasses = FinanceSyncRepository.class)
    @Import(JpaConfig.class)
    static class DatabaseConfig {
        @Bean
        JdbcTemplate jdbcTemplate(DataSource source) {
            return new JdbcTemplate(source);
        }

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource source) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(source);
            factory.setPackagesToScan("com.won.payday");
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of(
                    "hibernate.hbm2ddl.auto", "validate",
                    "hibernate.default_schema", "public",
                    "hibernate.jdbc.time_zone", "Asia/Seoul",
                    "hibernate.show_sql", "false"));
            return factory;
        }

        @Bean
        JpaTransactionManager transactionManager(EntityManagerFactory factory, DataSource source) {
            var manager = new JpaTransactionManager(factory);
            manager.setDataSource(source);
            return manager;
        }
    }
}
