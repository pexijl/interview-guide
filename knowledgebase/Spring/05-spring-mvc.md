# Spring MVC 请求处理流程

## 一次请求的处理链路

一次 HTTP 请求通常经过：

```text
Client
  -> Filter
  -> DispatcherServlet
  -> HandlerMapping
  -> HandlerInterceptor
  -> Controller
  -> Service
  -> Repository
  -> Response Result<T>
```

主要职责如下：

1. 容器接收 TCP/HTTP 请求并交给 Servlet。
2. `DispatcherServlet` 根据 URL 和 HTTP 方法查找处理器。
3. `HandlerAdapter` 调用 Controller 方法。
4. 参数解析器绑定请求参数、请求体和 Header。
5. 业务 Service 完成业务编排。
6. 返回值处理器把对象转换为 JSON。
7. 全局异常处理器统一转换异常响应。

## Controller 最佳实践

Controller 只负责路由、参数校验和委托：

```java
@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

  private final UserService userService;

  @PostMapping
  public Result<Long> create(@RequestBody @Valid CreateUserRequest request) {
    return Result.success(userService.create(request));
  }

  @GetMapping("/{id}")
  public Result<UserResponse> get(@PathVariable Long id) {
    return Result.success(userService.getById(id));
  }
}
```

对外响应统一使用 `Result<T>`，不要直接返回 Entity。

## 请求参数校验

优先使用不可变 record 和 Jakarta Validation：

```java
public record CreateUserRequest(
  @NotBlank String name,
  @Email String email
) {
}
```

常见校验注解：

- `@NotNull`
- `@NotBlank`
- `@Size`
- `@Min` / `@Max`
- `@Email`
- `@Pattern`

复杂跨字段校验可使用自定义 ConstraintValidator，不要把校验逻辑堆进 Controller。

## Filter 与 Interceptor 的区别

| 对比项 | Filter | HandlerInterceptor |
|---|---|---|
| 所属规范 | Servlet | Spring MVC |
| 执行范围 | 所有匹配的 Servlet 请求 | 由 Spring MVC 选中的 Handler |
| 是否能获取 Handler | 通常不能直接获取 | 可以 |
| 典型用途 | 编码、CORS、鉴权、请求包装 | 权限、审计、耗时统计 |

`Filter` 更适合底层通用能力，业务方法执行前后的拦截更适合 `HandlerInterceptor`。

## 全局异常处理

业务异常统一使用 `BusinessException`：

```java
throw new BusinessException(
  ErrorCode.USER_NOT_FOUND,
  "用户不存在"
);
```

全局异常处理器通常返回 HTTP 200 加业务状态码：

```java
@RestControllerAdvice
public class GlobalExceptionHandler {

  @ExceptionHandler(BusinessException.class)
  public Result<Void> handleBusinessException(BusinessException ex) {
    return Result.error(ex.getErrorCode(), ex.getMessage());
  }
}
```

不要直接抛出 `RuntimeException`；不要向前端暴露数据库堆栈、Token 或内部文件路径。

## 参数解析与返回值

常见注解：

- `@RequestParam`：查询参数或表单参数
- `@PathVariable`：URL 路径变量
- `@RequestBody`：JSON 请求体
- `@RequestHeader`：请求头
- `@CookieValue`：Cookie
- `@ModelAttribute`：表单和模型绑定

`@ResponseBody` 和 `ResponseEntity` 都可以控制返回结果，但统一项目响应格式时应优先固定使用 `Result<T>`。
