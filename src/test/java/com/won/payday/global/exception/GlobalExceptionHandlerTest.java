package com.won.payday.global.exception;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import static org.junit.jupiter.api.Assertions.*;

class GlobalExceptionHandlerTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("내부 오류는 예외 유형과 최대 다섯 코드 위치만 기록하고 민감한 상세를 숨김")
    void unexpectedErrorLogsOnlySafeLocations() {
        var exception = new IllegalStateException("SYNTHETIC_PRIVATE_MESSAGE",
            new IllegalArgumentException("SYNTHETIC_PRIVATE_CAUSE"));
        exception.addSuppressed(new RuntimeException("SYNTHETIC_PRIVATE_SUPPRESSED"));
        exception.setStackTrace(new StackTraceElement[] {
            new StackTraceElement("com.won.payday.transaction.service.TransactionClassificationPolicy",
                "classify", "SYNTHETIC_PRIVATE_FILENAME", 83),
            new StackTraceElement("com.won.payday.transaction.service.TransactionSnapshotClassifier",
                "classifyOwnedSnapshot", "TransactionSnapshotClassifier.java", 25),
            new StackTraceElement("example.CallSite", "third", "CallSite.java", 3),
            new StackTraceElement("example.CallSite", "fourth", "CallSite.java", 4),
            new StackTraceElement("example.CallSite", "fifth", "CallSite.java", 5),
            new StackTraceElement("example.CallSite", "sixth", "CallSite.java", 6)
        });
        var logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            var response = handler.handleUnexpected(exception);
            assertEquals(500, response.getStatusCode().value());
            var body = response.getBody();
            assertNotNull(body);
            assertFalse(body.success());
            assertNull(body.data());
            assertNotNull(body.error());
            assertEquals(ErrorCode.INTERNAL_ERROR.getCode(), body.error().code());
            assertEquals(ErrorCode.INTERNAL_ERROR.getMessage(), body.error().message());

            assertEquals(1, appender.list.size());
            var event = appender.list.getFirst();
            assertEquals(Level.ERROR, event.getLevel());
            assertNull(event.getThrowableProxy());
            String message = event.getFormattedMessage();
            assertTrue(message.contains("java.lang.IllegalStateException"));
            assertTrue(message.contains("TransactionClassificationPolicy#classify:83"));
            assertTrue(message.contains("TransactionSnapshotClassifier#classifyOwnedSnapshot:25"));
            assertTrue(message.contains("example.CallSite#fifth:5"));
            assertFalse(message.contains("example.CallSite#sixth:6"));
            assertFalse(message.contains("SYNTHETIC_PRIVATE"));
            assertFalse(message.contains("CallSite.java"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    @DisplayName("스택 위치가 없는 내부 오류도 일반 500 응답과 안전한 로그를 남김")
    void unexpectedErrorWithoutStack() {
        var exception = new IllegalStateException("SYNTHETIC_PRIVATE_MESSAGE");
        exception.setStackTrace(new StackTraceElement[0]);
        var logger = (Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            var response = handler.handleUnexpected(exception);
            assertEquals(500, response.getStatusCode().value());
            assertEquals(ErrorCode.INTERNAL_ERROR.getMessage(), response.getBody().error().message());
            assertEquals(1, appender.list.size());
            var event = appender.list.getFirst();
            assertTrue(event.getFormattedMessage().contains("발생 위치: 확인 불가"));
            assertFalse(event.getFormattedMessage().contains("SYNTHETIC_PRIVATE"));
            assertNull(event.getThrowableProxy());
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
