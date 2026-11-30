# Spring AOP 与代理机制

## 为什么需要 AOP

AOP（Aspect-Oriented Programming，面向切面编程）用于分离横切关注点，例如：

- 日志
- 权限校验
- 事务管理
- 限流
- 性能监控
- 方法调用审计

横切逻辑通常分为以下概念：

| 概念 | 含义 |
|---|---|
| Aspect | 切面，包含通知和切点 |
| JoinPoint | 程序执行点 |
| Pointcut | 匹配哪些 JoinPoint |
| Advice | 在匹配点执行的增强逻辑 |
| Weaving | 把增强逻辑织入目标对象 |

## 常见通知

```java
@Aspect
@Component
public class MethodLogAspect {

  @Before("@annotation(LogAction)")
  public void before(JoinPoint joinPoint) {
  }

  @Around("@annotation(LogAction)")
  public Object around(ProceedingJoinPoint joinPoint) throws Throwable {
    long start = System.nanoTime();
    try {
      return joinPoint.proceed();
    } finally {
      long cost = System.nanoTime() - start;
    }
  }

  @AfterReturning(
    value = "@annotation(LogAction)",
    returning = "result"
  )
  public void afterReturning(Object result) {
  }

  @AfterThrowing(
    value = "@annotation(LogAction)",
    throwing = "ex"
  )
  public void afterThrowing(Throwable ex) {
  }
}
```

通知执行顺序需要结合切面优先级判断；关键流程优先使用 `@Around`，非关键日志优先使用 `@Before` 或 `@AfterReturning`。

## JDK 动态代理与 CGLIB

Spring AOP 在代理类型上的选择主要取决于目标对象：

- 目标实现接口：优先使用 JDK 动态代理
- 目标没有实现接口：使用 CGLIB
- 可以通过配置强制使用 CGLIB

JDK 代理会基于接口创建代理类；CGLIB 基于目标类生成子类代理。因此：

- 私有方法不会被代理
- `final` 类或方法不适合 CGLIB 代理
- 静态方法不属于实例代理
- 同类内部方法调用通常不会经过代理

## 同类内部调用失效

下面的调用不会进入 `updateWithAudit` 的代理增强：

```java
@Service
public class UserService {

  public void update(UserRequest request) {
    updateWithAudit(request);
  }

  @Transactional
  public void updateWithAudit(UserRequest request) {
  }
}
```

原因是内部调用直接执行目标对象的方法，没有经过代理对象。

解决方案：

- 拆分成两个 Bean
- 注入自身代理时充分评估设计合理性
- 使用 `AopContext.currentProxy()`，但只应作为特殊场景下的补充
- 拆分业务编排和数据操作，避免大事务

## 切点表达式

常见切点包括：

```text
execution(public * interview.guide.service.*.*(..))
@annotation(interview.guide.common.annotation.RateLimit)
@within(org.springframework.stereotype.Service)
bean(*Service)
```

`execution` 基于方法签名，`@annotation` 基于方法注解，`bean` 基于 Bean 名称。切点表达式应该尽量窄，避免无关方法受到横切逻辑影响。

## 面试重点

1. Spring AOP 属于运行时代理还是编译时织入？
2. JDK 动态代理和 CGLIB 的区别？
3. 为什么同类内部调用会导致事务失效？
4. AOP 与 OOP 如何配合？
5. 切面中使用哪个通知时机最合适？
