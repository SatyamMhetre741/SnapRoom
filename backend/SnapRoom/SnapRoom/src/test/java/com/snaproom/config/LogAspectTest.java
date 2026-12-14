package com.snaproom.config;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.snaproom.repository.PhotoRepository;
import com.snaproom.repository.PhotoUserMatchRepository;
import com.snaproom.repository.RoomMemberRepository;
import com.snaproom.repository.RoomRepository;
import com.snaproom.service.RoomCleanupService;
import com.snaproom.service.StorageService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LogAspectTest {

    @Mock
    private RoomRepository roomRepository;

    @Mock
    private RoomMemberRepository roomMemberRepository;

    @Mock
    private PhotoRepository photoRepository;

    @Mock
    private PhotoUserMatchRepository photoUserMatchRepository;

    @Mock
    private StorageService storageService;

    @Test
    @DisplayName("LogAspect logs before RoomCleanupService.cleanupExpiredRooms runs")
    void testLogBeforeRoomCleaning() {
        RoomCleanupService target = new RoomCleanupService(
                roomRepository,
                roomMemberRepository,
                photoRepository,
                photoUserMatchRepository,
                storageService
        );
        when(roomRepository.findByExpiresAtBefore(any())).thenReturn(Collections.emptyList());

        AspectJProxyFactory proxyFactory = new AspectJProxyFactory(target);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAspect(new LogAspect());
        RoomCleanupService proxy = proxyFactory.getProxy();

        Logger aspectLogger = (Logger) LoggerFactory.getLogger(LogAspect.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        aspectLogger.addAppender(appender);
        try {
            proxy.cleanupExpiredRooms();
            assertThat(appender.list)
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .contains("Cleaning expired rooms");
        } finally {
            aspectLogger.detachAppender(appender);
            appender.stop();
        }
    }
}
