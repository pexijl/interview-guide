package com.manbo.common.config;

import com.manbo.modules.knowledgebase.config.KnowledgeBaseProperties;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.Min;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.ConfigurationPropertiesBindingPostProcessor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 知识库配置属性测试。
 *
 * <p>覆盖 {@link KnowledgeBaseProperties} 的三层契约：</p>
 * <ol>
 *   <li><b>元注解契约</b>：前缀、{@code @Validated}、{@code @Component}、{@code @Min(1)} 必须钉死，
 *       否则一旦有人改了 prefix，配置会静默不生效（拿到默认值 4 而不报错）；</li>
 *   <li><b>绑定契约</b>：kebab-case 与环境变量两种写法都要能落到字段上；</li>
 *   <li><b>校验契约</b>：小于 1 的值必须在启动阶段就被拒绝，而不是等到上传时才发现。</li>
 * </ol>
 *
 * <p>测试文件按既有目录约定放在 {@code com.manbo.common.config}，
 * 被测类本身在 {@code com.manbo.modules.knowledgebase.config}，两者包名不一致但不影响断言。</p>
 */
@DisplayName("知识库配置属性（app.knowledge-base）绑定与校验测试")
class KnowledgeBasePropertiesTest {

    /**
     * 与生产一致：通过 {@code @EnableConfigurationProperties} 注册，
     * 由 Spring Boot 完成「绑定 + 校验」。
     */
    private static final ApplicationContextRunner RUNNER = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    private static ValidatorFactory validatorFactory;
    private static Validator validator;

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(KnowledgeBaseProperties.class)
    static class PropertiesConfig {
    }

    @BeforeAll
    static void initValidator() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        if (validatorFactory != null) {
            validatorFactory.close();
        }
    }

    // ------------------------------------------------------------------ 元注解契约

    @Test
    @DisplayName("元注解：前缀为 app.knowledge-base，类上带 @Validated 与 @Component")
    void annotationContractIsPinned() throws NoSuchFieldException {
        ConfigurationProperties configurationProperties =
                KnowledgeBaseProperties.class.getAnnotation(ConfigurationProperties.class);
        assertThat(configurationProperties).isNotNull();
        assertThat(configurationProperties.prefix()).isEqualTo("app.knowledge-base");

        // @Validated 缺失会让 @Min(1) 变成一句摆设
        assertThat(KnowledgeBaseProperties.class.getAnnotation(Validated.class)).isNotNull();
        // @Component 保证被组件扫描注册
        assertThat(KnowledgeBaseProperties.class.getAnnotation(Component.class)).isNotNull();

        Min min = KnowledgeBaseProperties.class.getDeclaredField("maxConcurrentUploads")
                .getAnnotation(Min.class);
        assertThat(min).isNotNull();
        assertThat(min.value()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 默认值与绑定

    @Test
    @DisplayName("默认值：未配置时最大并发上传数为 4")
    void defaultValueIsFour() {
        assertThat(new KnowledgeBaseProperties().getMaxConcurrentUploads()).isEqualTo(4);

        RUNNER.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(KnowledgeBaseProperties.class);
            assertThat(context.getBean(KnowledgeBaseProperties.class).getMaxConcurrentUploads())
                    .isEqualTo(4);
        });
    }

    @Test
    @DisplayName("绑定：kebab-case 的 max-concurrent-uploads 生效")
    void bindsKebabCaseProperty() {
        RUNNER.withPropertyValues("app.knowledge-base.max-concurrent-uploads=7")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(KnowledgeBaseProperties.class).getMaxConcurrentUploads())
                            .isEqualTo(7);
                });
    }

    @Test
    @DisplayName("绑定：环境变量式写法（APP_KNOWLEDGE_BASE_MAX_CONCURRENT_UPLOADS）同样生效")
    void bindsEnvironmentStyleProperty() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesConfig.class)
                .withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                        new SystemEnvironmentPropertySource(
                                "systemEnvironment",
                                Map.of("APP_KNOWLEDGE_BASE_MAX_CONCURRENT_UPLOADS", "9"))))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(KnowledgeBaseProperties.class).getMaxConcurrentUploads())
                            .isEqualTo(9);
                });
    }

    @Test
    @DisplayName("绑定：非数字配置在启动阶段直接失败")
    void rejectsNonNumericValue() {
        RUNNER.withPropertyValues("app.knowledge-base.max-concurrent-uploads=abc")
                .run(context -> {
                    assertThat(context).hasFailed();
                    // 必须是转换失败，且指向这一个属性，而不是别处的启动错误
                    String failureChain = failureChainText(context.getStartupFailure());
                    assertThat(failureChain).contains("ConversionFailedException");
                    assertThat(failureChain).contains("max-concurrent-uploads");
                });
    }

    // ------------------------------------------------------------------ 校验

    @ParameterizedTest(name = "配置为 {0} 时启动失败")
    @ValueSource(ints = {0, -1})
    @DisplayName("校验：小于 1 的值被 @Min(1) 拒绝，启动阶段即失败")
    void rejectsValuesBelowMinimum(int invalidValue) {
        RUNNER.withPropertyValues("app.knowledge-base.max-concurrent-uploads=" + invalidValue)
                .run(context -> {
                    assertThat(context).hasFailed();
                    Throwable startupFailure = context.getStartupFailure();
                    assertThat(startupFailure).isNotNull();
                    // 失败必须来自校验本身，而不是别的绑定错误
                    String failureChain = failureChainText(startupFailure);
                    assertThat(failureChain).contains("BindValidationException");
                    assertThat(failureChain).contains("maxConcurrentUploads");
                });
    }

    @Test
    @DisplayName("校验：边界值 1 通过校验并生效")
    void acceptsMinimumValue() {
        RUNNER.withPropertyValues("app.knowledge-base.max-concurrent-uploads=1")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(KnowledgeBaseProperties.class).getMaxConcurrentUploads())
                            .isEqualTo(1);
                });
    }

    @Test
    @DisplayName("约束：@Min(1) 精确作用在 maxConcurrentUploads 字段上")
    void minConstraintTargetsMaxConcurrentUploads() {
        KnowledgeBaseProperties properties = new KnowledgeBaseProperties();
        properties.setMaxConcurrentUploads(0);

        Set<ConstraintViolation<KnowledgeBaseProperties>> violations = validator.validate(properties);
        assertThat(violations).hasSize(1);

        ConstraintViolation<KnowledgeBaseProperties> violation = violations.iterator().next();
        assertThat(violation.getPropertyPath().toString()).isEqualTo("maxConcurrentUploads");
        assertThat(violation.getConstraintDescriptor().getAnnotation().annotationType()).isEqualTo(Min.class);

        properties.setMaxConcurrentUploads(1);
        assertThat(validator.validate(properties)).isEmpty();
    }

    // ------------------------------------------------------------------ 装配路径

    @Test
    @DisplayName("装配：按 @Component 方式注册的 Bean 同样会被绑定并校验")
    void componentStyleBeanIsAlsoBoundAndValidated() {
        // 模拟生产的组件扫描：Bean 由 @Component 注册，绑定靠 ConfigurationProperties 后置处理器
        ApplicationContextRunner componentStyle = new ApplicationContextRunner()
                .withInitializer(context -> ConfigurationPropertiesBindingPostProcessor
                        .register((BeanDefinitionRegistry) context.getBeanFactory()))
                .withBean(KnowledgeBaseProperties.class);

        componentStyle.withPropertyValues("app.knowledge-base.max-concurrent-uploads=6")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(KnowledgeBaseProperties.class).getMaxConcurrentUploads())
                            .isEqualTo(6);
                });

        componentStyle.withPropertyValues("app.knowledge-base.max-concurrent-uploads=0")
                .run(context -> {
                    assertThat(context).hasFailed();
                    // 组件扫描路径下同样要有校验把关
                    assertThat(failureChainText(context.getStartupFailure()))
                            .contains("BindValidationException");
                });
    }

    @Test
    @DisplayName("配置漂移：application.yaml 的取值与代码默认值保持一致")
    void yamlValueMatchesCodeDefault() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> sources = loader.load("application", new ClassPathResource("application.yaml"));
        assertThat(sources).isNotEmpty();

        Binder binder = new Binder(ConfigurationPropertySources.from(sources));
        Integer configured = binder.bind("app.knowledge-base.max-concurrent-uploads", Integer.class).get();

        // yaml 改了而代码默认值没改（或反过来）都会让部署行为与预期不符，在这里挡住
        assertThat(configured).isEqualTo(new KnowledgeBaseProperties().getMaxConcurrentUploads());
    }

    // ------------------------------------------------------------------ 辅助方法

    /**
     * 拼接整条异常链上的 message，用来在不强绑异常包装类型的前提下定位失败原因。
     */
    private static String failureChainText(Throwable throwable) {
        StringBuilder builder = new StringBuilder();
        Throwable current = throwable;
        while (current != null) {
            builder.append(current.getClass().getName()).append(": ").append(current.getMessage()).append('\n');
            current = current.getCause();
        }
        return builder.toString();
    }
}
