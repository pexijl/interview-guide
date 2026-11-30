# Spring Bean 生命周期

## 生命周期概览

一个 singleton Bean 大致经历以下阶段：

1. Spring 执行 Bean 定义的扫描和注册。
2. 实例化对象。
3. 注入构造参数、字段或 Setter 依赖。
4. 执行 Aware 回调。
5. 执行 BeanPostProcessor 的初始化前处理。
6. 执行初始化方法。
7. 执行 BeanPostProcessor 的初始化后处理。
8. Bean 完成创建并放入容器。
9. 容器关闭时执行销毁方法。

核心流程可以概括为：

```text
实例化 -> 属性填充 -> 初始化前处理 -> 初始化 -> 初始化后处理 -> 可用
```

## 三种常见初始化方式

### `@PostConstruct`

```java
@Component
public class CacheWarmup {

  @PostConstruct
  public void init() {
    // 加载启动缓存
  }
}
```

这是最推荐的初始化方式，属于 JSR-250 注解。

### `InitializingBean`

```java
@Component
public class ConfigLoader implements InitializingBean {

  @Override
  public void afterPropertiesSet() {
    // 所有依赖已经注入
  }
}
```

该方式耦合 Spring 接口，不如 `@PostConstruct` 灵活。

### `@Bean(initMethod, destroyMethod)`

```java
@Bean(initMethod = "start", destroyMethod = "close")
public TaskWorker taskWorker() {
  return new TaskWorker();
}
```

适合无法修改源码的第三方类。

## 销毁回调

```java
@Component
public class FileWatcher {

  @PreDestroy
  public void close() {
    // 关闭线程、连接或文件句柄
  }
}
```

`@PreDestroy` 在容器正常关闭时执行；不要依赖它释放数据库或 Redis 中的业务数据。

## BeanPostProcessor

`BeanPostProcessor` 可以在初始化前后增强任意 Bean：

```java
@Component
public class AuditBeanPostProcessor implements BeanPostProcessor {

  @Override
  public Object postProcessAfterInitialization(Object bean, String beanName) {
    // 代理、日志、指标等横切能力通常在此处介入
    return bean;
  }
}
```

AOP 代理就是一个典型应用：原始 Bean 初始化后可以被包装成代理对象，代理对象在容器中替代原始对象。

## 循环依赖

以 A 和 B 相互注入为例，Spring 在构造器循环依赖时无法通过三级缓存直接解决完整对象，常见现象是启动失败。

错误示例：

```java
@Service
public class AService {
  public AService(BService bService) {
  }
}

@Service
public class BService {
  public BService(AService aService) {
  }
}
```

解决思路：

- 重构职责，消除双向依赖
- 使用中间服务或事件解耦
- 使用 `ObjectProvider` 做延迟获取
- 必要时使用 `@Lazy`

不要为了消除启动异常而滥用 `@Lazy`，否则问题会延迟到运行时。

## 面试重点

- BeanFactory 与 ApplicationContext 的创建过程
- BeanPostProcessor 和 AOP 代理的关系
- 构造器循环依赖与 Setter 循环依赖的区别
- singleton、prototype 的销毁机制
- `@PostConstruct` 与构造器中初始化的区别

