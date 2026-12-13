package com.manbo.infrastructure.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 架构边界守护测试：确保 {@code infrastructure/ai} 层对 {@code modules/*} 的反向依赖永久为 0。
 */
@DisplayName("AI 基础设施层架构边界守护")
class AiArchitectureBoundaryTest {

    @Test
    @DisplayName("infrastructure/ai 源码不得 import com.manbo.modules.*")
    void infrastructureAiMustNotDependOnModules() throws IOException {
        Path aiRoot = Path.of("src", "main", "java", "com", "manbo", "infrastructure", "ai");
        assertThat(aiRoot).exists().isDirectory();

        List<String> violations = new ArrayList<>();
        try (Stream<Path> files = Files.walk(aiRoot)) {
            List<Path> javaFiles = files
                    .filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".java"))
                    .toList();
            assertThat(javaFiles).isNotEmpty();

            for (Path file : javaFiles) {
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    String trimmed = lines.get(i).trim();
                    if (trimmed.startsWith("import com.manbo.modules.")
                            || trimmed.startsWith("import static com.manbo.modules.")) {
                        violations.add(aiRoot.relativize(file) + ":" + (i + 1) + " -> " + trimmed);
                    }
                }
            }
        }

        assertThat(violations)
                .as("检测到 infrastructure/ai 反向依赖 modules/*，请改用 infrastructure/ai/port 只读端口")
                .isEmpty();
    }
}
