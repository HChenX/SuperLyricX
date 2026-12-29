#!/usr/bin/env python3
# This file is part of SuperLyricX.
#
# Copyright (C) 2026 HChenX
#
# SuperLyricX is free software: you can redistribute it and/or modify
# it under the terms of the GNU General Public License as published by
# the Free Software Foundation, either version 3 of the License, or
# (at your option) any later version.
#
# SuperLyricX is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
# GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License
# along with SuperLyricX. If not, see <https://www.gnu.org/licenses/>.
#
# SPDX-License-Identifier: GPL-3.0-or-later
"""Generate formatted GitHub Release notes from git commits and built APK artifacts."""

from __future__ import annotations

import argparse
import hashlib
import re
import subprocess
import sys
from dataclasses import dataclass, field
from pathlib import Path

CONVENTIONAL_RE = re.compile(
    r"^(?P<type>[a-zA-Z]+)(?:\((?P<scope>[^)]+)\))?(?P<breaking>!)?:\s*(?P<desc>.+)$"
)
BULLET_RE = re.compile(r"^\s*[-*•]\s+(?P<text>.+)$")

CATEGORY_ORDER = [
    ("breaking", "⚠️ 破坏性变更 / Breaking Changes"),
    ("feat", "✨ 新增功能 / Features"),
    ("fix", "🐛 问题修复 / Bug Fixes"),
    ("perf", "⚡ 性能优化 / Performance"),
    ("ui", "🎨 界面与体验 / UI & UX"),
    ("refactor", "♻️ 架构与重构 / Refactor"),
    ("build", "🔧 构建与工程 / Build & Maintenance"),
    ("other", "📌 其他更新 / Other Changes"),
]

# Commit types that are pure housekeeping and grouped under Build & Maintenance
MAINTENANCE_TYPES = {"build", "ci", "chore", "docs", "test"}


@dataclass
class CommitEntry:
    sha: str
    short_sha: str
    subject: str
    body: str
    author: str
    category: str = "other"
    scope: str = ""
    description: str = ""
    bullets: list[str] = field(default_factory=list)


def run_git(repo_dir: Path, *args: str) -> str:
    proc = subprocess.run(
        ["git", *args],
        cwd=repo_dir,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    return proc.stdout if proc.returncode == 0 else ""


def find_previous_tag(repo_dir: Path, current_ref: str, current_tag: str) -> str:
    tags_raw = run_git(repo_dir, "tag", "--merged", current_ref, "--sort=-creatordate")
    for line in tags_raw.splitlines():
        tag = line.strip()
        if not tag or tag == current_tag:
            continue
        return tag
    # Fallback to git describe on parent commit
    desc = run_git(repo_dir, "describe", "--tags", "--abbrev=0", f"{current_ref}^").strip()
    if desc and desc != current_tag:
        return desc
    return ""


def classify_commit(subject: str, body: str) -> tuple[str, str, str]:
    match = CONVENTIONAL_RE.match(subject.strip())
    if match:
        ctype = match.group("type").lower()
        scope = (match.group("scope") or "").strip()
        breaking = bool(match.group("breaking")) or "BREAKING CHANGE" in body
        desc = match.group("desc").strip()

        if breaking:
            return "breaking", scope, desc
        if ctype == "feat":
            return "feat", scope, desc
        if ctype == "fix":
            return "fix", scope, desc
        if ctype == "perf":
            return "perf", scope, desc
        if ctype in ("ui", "style"):
            return "ui", scope, desc
        if ctype == "refactor":
            return "refactor", scope, desc
        if ctype in MAINTENANCE_TYPES:
            return "build", scope, desc
        return "other", scope, desc

    # Heuristic classification for non-conventional commit messages (English or Chinese)
    lower = subject.lower()
    if any(k in lower for k in ("新增", "添加", "支持", "feat", "add ", "support ")):
        return "feat", "", subject.strip()
    if any(k in lower for k in ("修复", "修正", "解决", "fix", "bug", "crash", "崩溃")):
        return "fix", "", subject.strip()
    if any(k in lower for k in ("优化", "加速", "性能", "perf", "optimiz")):
        return "perf", "", subject.strip()
    if any(k in lower for k in ("界面", "样式", "动画", "图标", "ui", "glass", "miuix")):
        return "ui", "", subject.strip()
    if any(k in lower for k in ("重构", "refactor")):
        return "refactor", "", subject.strip()
    return "other", "", subject.strip()


def extract_bullets(body: str) -> list[str]:
    bullets: list[str] = []
    for raw_line in body.splitlines():
        m = BULLET_RE.match(raw_line)
        if m:
            text = m.group("text").strip()
            if text:
                bullets.append(text)
    return bullets


def collect_commits(repo_dir: Path, prev_tag: str, current_ref: str) -> list[CommitEntry]:
    rev_range = f"{prev_tag}..{current_ref}" if prev_tag else current_ref
    sep_field = "\x1f"
    sep_record = "\x1e"
    fmt = f"%H{sep_field}%h{sep_field}%s{sep_field}%b{sep_field}%an{sep_record}"
    raw = run_git(repo_dir, "log", "--no-merges", f"--format={fmt}", rev_range)

    entries: list[CommitEntry] = []
    for record in raw.split(sep_record):
        record = record.strip("\r\n")
        if not record:
            continue
        parts = record.split(sep_field)
        if len(parts) < 5:
            continue
        sha, short_sha, subject, body, author = [p.strip() for p in parts[:5]]
        if not sha or not subject:
            continue
        category, scope, desc = classify_commit(subject, body)
        entries.append(
            CommitEntry(
                sha=sha,
                short_sha=short_sha,
                subject=subject,
                body=body,
                author=author,
                category=category,
                scope=scope,
                description=desc,
                bullets=extract_bullets(body),
            )
        )
    return entries


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def format_size(size_bytes: int) -> str:
    if size_bytes >= 1024 * 1024:
        return f"{size_bytes / (1024 * 1024):.2f} MB"
    if size_bytes >= 1024:
        return f"{size_bytes / 1024:.1f} KB"
    return f"{size_bytes} B"


def build_release_notes(
    repo_slug: str,
    tag: str,
    version_name: str,
    version_code: str,
    prev_tag: str,
    commits: list[CommitEntry],
    artifacts: list[Path],
    is_prerelease: bool,
    unsigned_warning: bool,
) -> str:
    lines: list[str] = []

    title_ver = version_name or tag.lstrip("v")
    code_suffix = f" ({version_code})" if version_code else ""
    lines.append(f"## SuperLyricX {title_ver}{code_suffix}")
    lines.append("")

    if is_prerelease:
        lines.append("> [!NOTE]")
        lines.append("> 当前为预发布版本（Pre-release），主要用于新特性测试与反馈，请按需升级。")
        lines.append("")

    if unsigned_warning:
        lines.append("> [!WARNING]")
        lines.append("> 本次构建未配置 Release 签名密钥，产物中包含未签名的 Release APK 与可直接安装的 Debug APK。")
        lines.append("")

    lines.append("### 更新日志 / Changelog")
    lines.append("")

    if not commits:
        lines.append("- 本次版本发布无新增代码提交记录。")
        lines.append("")
    else:
        grouped: dict[str, list[CommitEntry]] = {}
        for entry in commits:
            grouped.setdefault(entry.category, []).append(entry)

        show_sub_bullets = len(commits) <= 12
        for key, heading in CATEGORY_ORDER:
            items = grouped.get(key)
            if not items:
                continue
            lines.append(f"#### {heading}")
            for item in items:
                commit_link = f"[`{item.short_sha}`](https://github.com/{repo_slug}/commit/{item.sha})"
                scope_prefix = f"**{item.scope}**: " if item.scope else ""
                lines.append(f"- {scope_prefix}{item.description} ({commit_link})")
                if show_sub_bullets and item.bullets:
                    for b in item.bullets[:4]:
                        lines.append(f"  - {b}")
            lines.append("")

    if artifacts:
        lines.append("### 构建产物与校验 / Artifacts & Checksums")
        lines.append("")
        lines.append("| 文件 | 大小 | SHA-256 |")
        lines.append("| --- | ---: | --- |")
        for art in sorted(artifacts, key=lambda p: p.name):
            if not art.is_file():
                continue
            lines.append(f"| `{art.name}` | {format_size(art.stat().st_size)} | `{sha256_file(art)}` |")
        lines.append("")

    lines.append("### 插件开发依赖 / Plugin API (JitPack)")
    lines.append("")
    lines.append("```kotlin")
    lines.append("dependencies {")
    lines.append(f'    compileOnly("com.github.HChenX:SuperLyricX:{tag}")')
    lines.append("}")
    lines.append("```")
    lines.append("")

    if prev_tag:
        lines.append(
            f"**完整变更对比**：[{prev_tag}...{tag}](https://github.com/{repo_slug}/compare/{prev_tag}...{tag})"
        )
        lines.append("")

    return "\n".join(lines).rstrip() + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate formatted GitHub Release notes.")
    parser.add_argument("--repo-dir", type=Path, default=Path.cwd())
    parser.add_argument("--repo-slug", default="HChenX/SuperLyricX")
    parser.add_argument("--tag", required=True, help="Release tag name (e.g. 1.0.1)")
    parser.add_argument("--current-ref", default="HEAD", help="Git ref for current release commit")
    parser.add_argument("--prev-tag", default="", help="Previous tag (auto-detected when omitted)")
    parser.add_argument("--version-name", default="", help="Android versionName")
    parser.add_argument("--version-code", default="", help="Android versionCode")
    parser.add_argument("--prerelease", action="store_true")
    parser.add_argument("--unsigned-warning", action="store_true")
    parser.add_argument("--artifact", action="append", default=[], help="Path to built APK/artifact")
    parser.add_argument("--output", type=Path, default=None, help="Output markdown path (stdout if omitted)")
    args = parser.parse_args()

    prev_tag = args.prev_tag.strip() or find_previous_tag(args.repo_dir, args.current_ref, args.tag)
    commits = collect_commits(args.repo_dir, prev_tag, args.current_ref)
    artifacts = [Path(p) for p in args.artifact if Path(p).is_file()]

    notes = build_release_notes(
        repo_slug=args.repo_slug,
        tag=args.tag,
        version_name=args.version_name,
        version_code=args.version_code,
        prev_tag=prev_tag,
        commits=commits,
        artifacts=artifacts,
        is_prerelease=args.prerelease,
        unsigned_warning=args.unsigned_warning,
    )

    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(notes, encoding="utf-8")
    else:
        sys.stdout.write(notes)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
