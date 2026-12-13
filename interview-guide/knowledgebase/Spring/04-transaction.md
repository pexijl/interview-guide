# Spring 声明式事务

## 基础用法

声明式事务通常放在 Service 层：

```java
@Service
@RequiredArgsConstructor
public class TransferService {

  private final AccountRepository accountRepository;

  @Transactional
  public void transfer(Long fromId, Long toId, BigDecimal amount) {
    Account from = accountRepository.findById(fromId).orElseThrow();
    Account to = accountRepository.findById(toId).orElseThrow();

    from.debit(amount);
    to.credit(amount);
  }
}
```

方法正常返回时提交，抛出运行时异常时回滚。事务范围应只覆盖数据库操作，不包含 LLM、S3、HTTP 等外部调用。

## 回滚规则

默认只回滚：

- `RuntimeException`
- `Error`

受检异常默认不回滚：

```java
@Transactional(rollbackFor = Exception.class)
public void execute() throws IOException {
}
```

只有在业务确实需要对受检异常回滚时才设置 `rollbackFor`。

## 隔离级别

```java
@Transactional(isolation = Isolation.READ_COMMITTED)
```

常见级别：

| 隔离级别 | 说明 |
|---|---|
| `READ_UNCOMMITTED` | 可读取未提交数据 |
| `READ_COMMITTED` | 只能读取已提交数据，通常是数据库默认级别 |
| `REPEATABLE_READ` | 同一事务内重复读结果通常一致 |
| `SERIALIZABLE` | 串行化，最强隔离但并发最低 |

实际项目中通常先使用数据库默认隔离级别，再根据脏读、不可重复读或幻读场景调整。

## 传播行为

传播行为描述事务方法被嵌套调用时如何处理事务：

| 行为 | 说明 |
|---|---|
| `REQUIRED` | 默认；加入当前事务，没有则新建 |
| `REQUIRES_NEW` | 挂起当前事务，新建独立事务 |
| `SUPPORTS` | 有事务则加入，没有则以非事务运行 |
| `MANDATORY` | 必须存在当前事务，否则抛异常 |
| `NOT_SUPPORTED` | 以非事务方式运行并挂起当前事务 |
| `NEVER` | 当前存在事务则抛异常 |
| `NESTED` | 使用保存点嵌套执行 |

例如审计日志需要独立提交，可以使用：

```java
@Transactional(propagation = Propagation.REQUIRES_NEW)
public void saveAudit(AuditLog log) {
}
```

但独立事务不能保证业务整体一致性，只适合可以独立存在的日志、消息状态等场景。

## 常见失效场景

### 同类内部调用

```java
public void execute() {
  update(); // 没有经过代理
}

@Transactional
public void update() {
}
```

拆分为两个 Bean，或者由编排类调用被代理对象。

### 异常被捕获

```java
@Transactional
public void save() {
  try {
    repository.save(new Entity());
  } catch (RuntimeException ex) {
    // 异常被吞掉，事务可能正常提交
  }
}
```

捕获异常后需要调用 `TransactionAspectSupport.currentTransactionStatus().setRollbackOnly()`，或者让异常继续向上传播。

### 非 public 方法

基于代理的 `@Transactional` 通常只拦截 public 方法。不要为了事务把业务方法都改成 public；优先检查代理和方法可见性的设计。

### 非托管对象直接调用代理类

只有通过 Spring 容器获取的代理对象，其代理增强才会生效。

## 乐观锁与悲观锁

高并发场景中，事务内应考虑：

- 乐观锁：使用版本号或 CAS，冲突时重试或提示业务冲突
- 悲观锁：使用 `SELECT ... FOR UPDATE` 等数据库锁
- 唯一约束：兜底并发重复写入

锁必须保持短暂持有，不要在事务中等待用户输入、调用外部接口或执行长任务。

## 面试重点

- `@Transactional` 为什么默认回滚 RuntimeException？
- 自调用为什么会失效？
- 传播行为和隔离级别有什么区别？
- 如何避免长事务？
- 壁垒型外部调用能否放在事务中？
