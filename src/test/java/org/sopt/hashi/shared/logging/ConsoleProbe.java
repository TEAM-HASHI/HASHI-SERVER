package org.sopt.hashi.shared.logging;

import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.logging.LoggingInitializationContext;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.core.env.StandardEnvironment;

/** 별도 JVM에서 배포 JAR의 로깅 설정을 읽어 테스트 프로세스의 로거를 건드리지 않는다. */
public class ConsoleProbe {
    public static void main(String[] profiles) {
        var environment = new StandardEnvironment();
        environment.setActiveProfiles(profiles);
        var logging = LoggingSystem.get(ConsoleProbe.class.getClassLoader());
        logging.beforeInitialize();
        logging.initialize(new LoggingInitializationContext(environment), "classpath:logback-spring.xml", null);
        MDC.put("userId", "secret");
        MDC.put("requestId", "54dc731f-0b27-45ed-9f87-dea67dee4120");
        LoggerFactory.getLogger(ConsoleProbe.class).atError()
                .addKeyValue("event", "http_error")
                .addKeyValue("errorCode", "COMMON-500")
                .addKeyValue("exceptionOrigin", "org.sopt.hashi.review.service.MyReviewService.resolveReservation")
                .addKeyValue("token", "secret")
                .setCause(new IllegalStateException("secret SQL"))
                .log("secret address");
    }
}
