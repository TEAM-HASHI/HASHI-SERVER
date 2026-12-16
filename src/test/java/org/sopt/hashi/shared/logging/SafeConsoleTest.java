package org.sopt.hashi.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("integration")
class SafeConsoleTest {
    @Test
    void 배포_JAR의_개발과_운영_프로필은_안전한_JSON_한줄만_내보낸다(@TempDir Path dir) throws Exception {
        var classes = Path.of(ConsoleProbe.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        for (String profile : List.of("dev", "prod")) {
            Path file = dir.resolve(profile + ".log");
            Process process = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Dloader.path=" + classes, "-Dloader.main=" + ConsoleProbe.class.getName(),
                    "-cp", System.getProperty("location.maintenance.jar"),
                    "org.springframework.boot.loader.launch.PropertiesLauncher", profile)
                    .redirectOutput(file.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
            try {
                assertThat(process.waitFor(20, TimeUnit.SECONDS)).isTrue();
                assertThat(process.exitValue()).isZero();
            } finally {
                process.destroyForcibly();
            }
            String json = java.nio.file.Files.readString(file, StandardCharsets.UTF_8);
            assertThat(json.lines()).hasSize(1);
            assertThat(json).startsWith("{\"schema\":\"hashi.v1\",").doesNotContain("secret", "SQL", "userId", "stack");
            var result = new ObjectMapper().readTree(json);
            assertThat(result.path("level").textValue()).isEqualTo("ERROR");
            assertThat(result.path("event").textValue()).isEqualTo("http_error");
            assertThat(result.path("errorCode").textValue()).isEqualTo("COMMON-500");
            assertThat(result.path("exceptionOrigin").textValue()).endsWith("MyReviewService.resolveReservation");
            assertThat(result.path("exceptionType").textValue()).isEqualTo("IllegalStateException");
        }
    }
}
