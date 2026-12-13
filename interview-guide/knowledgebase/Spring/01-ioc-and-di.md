# Spring IoC 与依赖注入

## 核心概念

**IoC（Inversion of Control，控制反转）** 是把对象的创建、组装和生命周期管理交给 Spring 容器。业务代码不再直接使用 `new` 创建依赖，而是向容器声明需要什么。

**DI（Dependency Injection，依赖注入）** 是 IoC 的具体实现方式。常见形式包括：

- 构造器注入
- Setter 注入
- 字段注入

推荐优先使用构造器注入：

```java
@Service
@RequiredArgsConstructor
public class UserService {
  private final UserRepository userRepository;

  public User findById(Long id) {
    return userRepository.findById(id)
      .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND, "用户不存在"));
  }
}
```

构造器注入可以保证依赖不为 `null`、便于编写单元测试，并避免循环依赖和可变状态。

## Bean 的创建方式

### 组件扫描

```java
@Component
public class SmsSender {
}

@Service
public class LoginService {
}

@Repository
public class UserRepository {
}

@Configuration
public class CacheConfiguration {
}
```

`@Component` 是通用组件注解；`@Service`、`@Repository` 和 `@Controller` 分别表达业务语义，底层都可能由组件扫描发现。

### Java 配置

```java
@Configuration
public class RedisConfiguration {

  @Bean
  public ObjectMapper objectMapper() {
    return new ObjectMapper();
  }
}
```

`@Bean` 适合创建第三方类对象、封装复杂初始化逻辑或需要自定义构造过程的 Bean。

## 容器如何解决依赖

Spring 根据 Bean 的类型、限定名和作用域在容器中查找依赖。

```java
@Service
public class PaymentService {

  public PaymentService(
    @Qualifier("alipayGateway") PaymentGateway gateway
  ) {
  }
}
```

如果存在多个实现，可以使用：

- `@Primary` 指定默认实现
- `@Qualifier` 指定精确实现
- 构造器注入多个实现后由业务层选择

不要把 Bean 的选择逻辑散落在各处；当策略较多时，优先使用注册表或工厂模式集中管理。

## 常见作用域

| 作用域 | 生命周期 |
|---|---|
| `singleton` | 每个容器中默认只创建一个实例 |
| `prototype` | 每次获取都创建新实例 |
| `request` | 每个 HTTP 请求一个实例 |
| `session` | 每个 HTTP Session 一个实例 |
| `application` | ServletContext 生命周期内一个实例 |

绝大多数业务 Bean 应使用默认的 `singleton`，但不能在其中保存用户级可变状态。

## 面试常见问题

1. **Spring IoC 和 DI 的区别是什么？**  
   IoC 是设计原则，DI 是把依赖传入对象的实现方式。

2. **为什么推荐构造器注入？**  
   依赖不可变、对象创建后处于完整状态、便于测试，并能在编译期暴露缺失依赖。

3. **`@Component` 与 `@Bean` 有什么区别？**  
   前者由类级组件扫描创建；后者在配置类中显式声明，适合外部库和自定义创建逻辑。

4. **接口有多个实现如何注入？**  
   使用 `@Primary`、`@Qualifier`，或注入 `List<T>` 后由策略方法选择。

