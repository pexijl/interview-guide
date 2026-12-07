# Conventional Commits `commit-msg` Hook

一个轻量、零依赖的 Bash Git Hook 脚本，用于在 `git commit` 阶段强制校验提交信息是否符合 [Conventional Commits](https://www.conventionalcommits.org/) 规范。

## 特性

- **零外部依赖**：纯 Bash + coreutils 实现，无需 Node.js、Husky 或 Commitlint。
- **规范校验**：严格匹配 `<type>[(<scope>)][!]: <subject>` 格式，支持破坏性变更标记（`!`），并要求 subject 以非空白字符开头。
- **智能放行**：自动跳过 Git 生成的 `Merge`、`Revert`、`Reapply`、`fixup!`、`squash!`、`amend!` 提交。
- **质量守门**：拦截空提交、超过 72 字符的标题以及末尾带中英文句号的标题。
- **跨平台兼容**：自动过滤 Windows 提交信息中的 `CRLF` 回车符；标题长度按 Unicode 字符计数，不受 locale 影响（C/POSIX locale 下中文不会被按字节误判）。
- **日志友好**：仅当 `stderr` 是终端且未设置 `NO_COLOR` 时输出颜色，避免污染 IDE / CI 日志。
- **模板兼容**：取第一个非注释、非空行作为标题，兼容 `commit.template` 与 `git commit -v`。

---

## 快速开始

### 方式一：仓库级启用（推荐，团队共享）

仓库已通过 `.gitattributes` 固定 `.githooks/*` 为 LF 行尾，并已为脚本记录可执行位。启用只需：

```bash
git config core.hooksPath .githooks
```

克隆后首次启用同上命令（该配置写在本地 `.git/config`，不随版本库分发）。

### 方式二：仅复制到本地 hooks 目录（个人使用）

1. 将 `commit-msg` 脚本复制到项目根目录下的 `.git/hooks/commit-msg`。
2. 赋予执行权限：

```bash
chmod +x .git/hooks/commit-msg
```

---

## 规则说明

| 规则 | 说明 |
|---|---|
| type | 必须小写，取值见脚本提示（`feat` / `fix` / `docs` / `style` / `refactor` / `perf` / `test` / `build` / `ci` / `chore` / `revert`） |
| scope | 可选，仅允许字母、数字与 `.` `_` `/` `-`；**不支持逗号分隔多个 scope** |
| `!` | 可选，标记破坏性变更，如 `feat(api)!: ...` |
| subject | 必填，首字符不能是空白，标题总长 ≤ 72 字符，末尾不能带 `。` 或 `.` |

## 调试

- 临时跳过校验：`git commit --no-verify -m "..."`
- 关闭彩色输出：`NO_COLOR=1 git commit ...`
- 校验失败时脚本会打印「当前输入」与允许的 type 列表，按提示修改即可。
