#!/usr/bin/env python3
"""打印目录树，并自动遵守 .gitignore 规则。

遍历时先读 `.gitignore` 再决定是否进入子目录：被忽略的目录直接剪枝，不再
读取其中任何条目。所以在大仓库上比 `find .` 少走大量 IO，输出也不会混入
`.obsidian/`、`.agents/`、`node_modules/` 这类噪声。

规则实现覆盖常用语义：注释与空行、`!` 取反、尾随 `/` 仅匹配目录、前导 `/`
锚定、`*` / `?` / `[...]` 通配、`**` 跨层、嵌套 `.gitignore`（深层规则优先、
同一文件后行覆盖前行），以及 `.git/info/exclude`。最后匹配到的规则决定结果，
与 git 一致。

用法:
    python scripts/tree.py
    python scripts/tree.py --path 02-Areas --depth 2
    python scripts/tree.py --format md > tree.md
    python scripts/tree.py --show-ignored

退出码:
    0  正常输出
    1  参数或运行环境错误
"""

from __future__ import annotations

import argparse
import fnmatch
import json
import os
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

# 无论 .gitignore 怎么写都跳过的版本库元数据目录
ALWAYS_SKIP = frozenset({".git", ".hg", ".svn"})

UNICODE_CHARS = {"branch": "├── ", "last": "└── ", "pipe": "│   ", "blank": "    "}
ASCII_CHARS = {"branch": "|-- ", "last": "`-- ", "pipe": "|   ", "blank": "    "}


# --------------------------------------------------------------------------- #
# .gitignore 规则
# --------------------------------------------------------------------------- #


@dataclass(frozen=True)
class Rule:
    """一条已编译的 gitignore 规则。"""

    regex: re.Pattern[str]
    negate: bool
    dir_only: bool
    base: str  # 规则所属 .gitignore 所在目录，相对根的 posix 路径；根为空串

    def matches(self, rel: str, is_dir: bool) -> bool:
        """判断相对根的 posix 路径 rel 是否命中本规则。"""
        if self.dir_only and not is_dir:
            return False
        if self.base:
            if rel == self.base:
                sub = ""
            elif rel.startswith(self.base + "/"):
                sub = rel[len(self.base) + 1 :]
            else:
                return False
        else:
            sub = rel
        return self.regex.match(sub) is not None


def _strip_trailing_spaces(line: str) -> str:
    """去掉行尾未转义的空格（git 的约定）。"""
    end = len(line)
    while end > 0 and line[end - 1] == " ":
        escapes = 0
        i = end - 2
        while i >= 0 and line[i] == "\\":
            escapes += 1
            i -= 1
        if escapes % 2 == 1:  # 空格被反斜杠转义，保留
            break
        end -= 1
    return line[:end]


def _translate_segment(seg: str) -> str:
    """把不含 `/` 的一段通配符翻译成正则片段。"""
    out: list[str] = []
    i = 0
    while i < len(seg):
        ch = seg[i]
        if ch == "*":
            out.append("[^/]*")
        elif ch == "?":
            out.append("[^/]")
        elif ch == "[":
            j = i + 1
            if j < len(seg) and seg[j] in "!^":
                j += 1
            if j < len(seg) and seg[j] == "]":  # []abc] 里的 ] 是成员
                j += 1
            while j < len(seg) and seg[j] != "]":
                j += 1
            if j >= len(seg):  # 没有闭合，按字面量处理
                out.append(r"\[")
            else:
                body = seg[i + 1 : j]
                if body.startswith("!"):
                    body = "^" + body[1:]
                out.append("[" + body + "]")
                i = j
        elif ch == "\\" and i + 1 < len(seg):
            i += 1
            out.append(re.escape(seg[i]))
        else:
            out.append(re.escape(ch))
        i += 1
    return "".join(out)


def _build_body(segs: list[str]) -> str:
    """把按 `/` 切开的模式拼成正则主体，`**` 单独处理。"""
    out: list[str] = []
    for i, seg in enumerate(segs):
        last = i == len(segs) - 1
        if seg == "**":
            # 末段 `a/**` 表示 a 下的一切；中间或开头表示零到多层目录
            out.append(".*" if last else "(?:[^/]+/)*")
            continue
        out.append(_translate_segment(seg))
        if not last:
            out.append("/")
    return "".join(out)


def compile_rule(line: str, base: str) -> Rule | None:
    """把一行 .gitignore 编译成 Rule；注释、空行与无效行返回 None。"""
    s = _strip_trailing_spaces(line.rstrip("\r\n"))
    if not s or s.startswith("#"):
        return None

    negate = False
    if s.startswith("!"):
        negate = True
        s = s[1:]
    elif s.startswith("\\!") or s.startswith("\\#"):
        s = s[1:]
    if not s:
        return None

    dir_only = s.endswith("/")
    if dir_only:
        s = s[:-1]
    anchored = s.startswith("/")
    if anchored:
        s = s[1:]
    if not s:
        return None

    # 模式里出现 `/` 或前导 `/` 时，相对规则所在目录锚定；否则匹配任意层级
    loose = not (anchored or "/" in s)
    body = _build_body(s.split("/"))
    prefix = "(?:[^/]+/)*" if loose else ""
    try:
        regex = re.compile("^" + prefix + body + r"\Z")
    except re.error:
        return None
    return Rule(regex=regex, negate=negate, dir_only=dir_only, base=base)


def load_rules(gitignore: Path, base: str) -> list[Rule]:
    """读取一个 .gitignore（或 git 的 exclude 文件）并编译其中的规则。"""
    try:
        text = gitignore.read_text(encoding="utf-8-sig", errors="replace")
    except OSError:
        return []
    rules: list[Rule] = []
    for line in text.splitlines():
        rule = compile_rule(line, base)
        if rule is not None:
            rules.append(rule)
    return rules


def is_ignored(rel: str, is_dir: bool, rules: list[Rule]) -> bool:
    """从后往前找第一条命中的规则：取反规则命中即视为不忽略。"""
    for rule in reversed(rules):
        if rule.matches(rel, is_dir):
            return not rule.negate
    return False


# --------------------------------------------------------------------------- #
# 目录扫描
# --------------------------------------------------------------------------- #


@dataclass
class Node:
    name: str
    is_dir: bool
    is_link: bool = False
    size: int | None = None
    children: list["Node"] = field(default_factory=list)


@dataclass
class Stats:
    dirs: int = 0
    files: int = 0
    ignored: int = 0
    truncated: bool = False
    ignored_paths: list[str] = field(default_factory=list)


def scan(
    dir_path: Path,
    rel: str,
    level: int,
    inherited: list[Rule],
    args: argparse.Namespace,
    stats: Stats,
) -> list[Node]:
    """扫描一个目录，返回按「目录优先 + 名称」排序的节点列表。"""
    rules = inherited
    if args.use_gitignore:
        local = load_rules(dir_path / ".gitignore", rel)
        if local:
            rules = inherited + local

    try:
        with os.scandir(dir_path) as it:
            entries = list(it)
    except OSError as exc:
        print(
            f"[警告] 无法读取目录：{dir_path}（{exc.strerror or exc}）",
            file=sys.stderr,
        )
        return []

    pairs: list[tuple[os.DirEntry[str], bool]] = []
    for entry in entries:
        try:
            is_dir = entry.is_dir(follow_symlinks=False)
        except OSError:
            is_dir = False
        pairs.append((entry, is_dir))
    pairs.sort(key=lambda p: (not p[1], p[0].name.casefold()))

    nodes: list[Node] = []
    for entry, is_dir in pairs:
        if stats.truncated:
            break
        name = entry.name
        child_rel = f"{rel}/{name}" if rel else name

        if is_dir and name in ALWAYS_SKIP and not args.show_hidden_vcs:
            stats.ignored += 1
            if args.show_ignored:
                stats.ignored_paths.append(child_rel + "/")
            continue
        if args.exclude and any(fnmatch.fnmatch(name, pat) for pat in args.exclude):
            stats.ignored += 1
            if args.show_ignored:
                stats.ignored_paths.append(child_rel)
            continue

        try:
            is_link = entry.is_symlink()
        except OSError:
            is_link = False

        if is_ignored(child_rel, is_dir, rules):
            stats.ignored += 1
            if args.show_ignored:
                stats.ignored_paths.append(child_rel + ("/" if is_dir else ""))
            continue

        if stats.dirs + stats.files >= args.max_entries:
            stats.truncated = True
            break

        node = Node(name=name, is_dir=is_dir, is_link=is_link)
        if is_dir:
            stats.dirs += 1
            if not is_link and (args.depth is None or level + 1 <= args.depth):
                node.children = scan(dir_path / name, child_rel, level + 1, rules, args, stats)
        else:
            stats.files += 1
            if args.size:
                try:
                    node.size = entry.stat(follow_symlinks=False).st_size
                except OSError:
                    node.size = None
        nodes.append(node)

    return nodes


# --------------------------------------------------------------------------- #
# 输出
# --------------------------------------------------------------------------- #


def format_size(size: int) -> str:
    value = float(size)
    for unit in ("B", "K", "M", "G"):
        if value < 1024 or unit == "G":
            return f"{value:.0f}{unit}" if unit == "B" else f"{value:.1f}{unit}"
        value /= 1024
    return f"{value:.1f}G"


def render(
    nodes: list[Node],
    prefix: str,
    lines: list[str],
    args: argparse.Namespace,
    chars: dict[str, str],
) -> None:
    for i, node in enumerate(nodes):
        last = i == len(nodes) - 1
        label = node.name + ("/" if node.is_dir else "")
        if node.is_link:
            label += "@"
        if args.size and node.size is not None:
            label += f"  [{format_size(node.size)}]"
        lines.append(prefix + (chars["last"] if last else chars["branch"]) + label)
        if node.children:
            render(node.children, prefix + (chars["blank"] if last else chars["pipe"]), lines, args, chars)


def to_dict(nodes: list[Node]) -> list[dict[str, object]]:
    out: list[dict[str, object]] = []
    for node in nodes:
        item: dict[str, object] = {"name": node.name, "type": "dir" if node.is_dir else "file"}
        if node.is_link:
            item["link"] = True
        if node.size is not None:
            item["size"] = node.size
        if node.children:
            item["children"] = to_dict(node.children)
        out.append(item)
    return out


def summary(stats: Stats) -> str:
    parts = [f"{stats.dirs} 个目录", f"{stats.files} 个文件"]
    text = "，".join(parts)
    if stats.ignored:
        text += f"；已跳过 {stats.ignored} 项被 .gitignore / 排除规则过滤的条目"
    if stats.truncated:
        text += "；输出已达 --max-entries 上限，后续内容未列出"
    return text


def can_encode(text: str) -> bool:
    encoding = sys.stdout.encoding or "utf-8"
    try:
        text.encode(encoding)
        return True
    except (UnicodeEncodeError, LookupError, AttributeError):
        return False


def configure_stdio() -> None:
    """输出被重定向（管道/文件）时改用 UTF-8，避免中文乱码。

    交互式终端沿用系统控制台代码页（如 Windows 简体中文环境的 GBK），
    以便在真实命令行中正确显示中文。
    """
    for name in ("stdout", "stderr"):
        stream = getattr(sys, name, None)
        if stream is None:
            continue
        try:
            if not stream.isatty():
                stream.reconfigure(encoding="utf-8", errors="replace")
        except (AttributeError, ValueError, OSError):
            pass


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="tree",
        description="打印目录树，自动遵守 .gitignore（被忽略的目录不进入，减少 IO）。",
    )
    parser.add_argument("--path", default=".", metavar="DIR", help="起始目录，默认当前目录")
    parser.add_argument("--depth", type=int, default=None, metavar="N", help="最大显示层数，默认不限")
    parser.add_argument(
        "--format",
        choices=("tree", "md", "json"),
        default="tree",
        help="输出格式：tree 纯文本（默认）、md 围栏代码块、json 结构化",
    )
    parser.add_argument("--size", action="store_true", help="显示文件大小（会对每个文件额外 stat）")
    parser.add_argument(
        "--max-entries",
        type=int,
        default=5000,
        metavar="N",
        help="条目上限，防止大仓库输出爆炸，默认 5000",
    )
    parser.add_argument(
        "--exclude",
        action="append",
        default=[],
        metavar="GLOB",
        help="额外排除的名称通配符，可重复，如 --exclude '*.log'",
    )
    parser.add_argument("--no-gitignore", dest="use_gitignore", action="store_false", help="忽略所有 .gitignore 规则")
    parser.add_argument("--show-ignored", action="store_true", help="在标准错误列出被过滤的条目")
    parser.add_argument("--show-hidden-vcs", action="store_true", help="连 .git/.hg/.svn 也列出来（默认跳过）")
    parser.add_argument("--ascii", action="store_true", help="用 ASCII 连接符，兼容不支持的终端编码")
    parser.add_argument("--no-stats", action="store_true", help="不打印末尾统计行")
    return parser


def main(argv: list[str] | None = None) -> int:
    configure_stdio()
    args = build_parser().parse_args(argv)

    root = Path(args.path).expanduser()
    if not root.is_dir():
        print(f"[错误] 目录不存在或不是目录：{root}", file=sys.stderr)
        return 1
    root = root.resolve()

    if args.depth is not None and args.depth < 0:
        print("[错误] --depth 不能为负数。", file=sys.stderr)
        return 1
    if args.max_entries <= 0:
        print("[错误] --max-entries 必须为正整数。", file=sys.stderr)
        return 1

    base_rules: list[Rule] = []
    if args.use_gitignore:
        # git 的全局排除文件优先于各级 .gitignore，因此放在列表最前
        base_rules.extend(load_rules(root / ".git" / "info" / "exclude", ""))
        base_rules.extend(load_rules(root / ".gitignore", ""))

    stats = Stats()
    nodes = scan(root, "", 1, base_rules, args, stats)

    chars = ASCII_CHARS if (args.ascii or not can_encode("├└│─")) else UNICODE_CHARS
    root_label = (root.name or str(root)) + "/"
    lines = [root_label]
    render(nodes, "", lines, args, chars)

    if args.format == "json":
        payload = {
            "root": str(root),
            "tree": to_dict(nodes),
            "stats": {
                "dirs": stats.dirs,
                "files": stats.files,
                "ignored": stats.ignored,
                "truncated": stats.truncated,
            },
        }
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    elif args.format == "md":
        print("```text")
        print("\n".join(lines))
        print("```")
        if not args.no_stats:
            print()
            print(summary(stats))
    else:
        print("\n".join(lines))
        if not args.no_stats:
            print()
            print(summary(stats))

    if args.show_ignored:
        if stats.ignored_paths:
            print("\n[已过滤]", file=sys.stderr)
            for path in stats.ignored_paths:
                print(f"  {path}", file=sys.stderr)
        else:
            print("\n[已过滤] 无", file=sys.stderr)

    return 0


if __name__ == "__main__":
    sys.exit(main())
