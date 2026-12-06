#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""按惯例校验 RELEASE_NOTES.md，不合规就发不了版。

惯例结构（Keep a Changelog 变体）：

    ## v2.3.0

    ### ✨ 新增
    - 一句话说完做了什么
    ### ⚡ 优化
    - 一句话
    ### 🐛 修复
    - 一句话

    ## 安装
    ## 说明

规则：
  1. 首个非空行是版本标题 `## v<版本>` 或 `## <版本>`
  2. 分类只认 ✨ 新增 / ⚡ 优化 / 🐛 修复 / 🗑 移除，且必须按这个顺序出现
  3. 每个分类下至少一条 `- ` 条目，条目一律单行
  4. 全篇条目 3–12 条
  5. 禁止旧的 `- 🎉…🎉` 摘要条目
  6. 必须有 `## 安装`（写明能否覆盖安装、支持的 Android 版本）和 `## 说明`（免责声明）
  7. 不写实现细节、不留占位符

用法：python3 scripts/check_release_notes.py [RELEASE_NOTES.md]
不合规时逐条打印原因，退出码 1。
"""
import re
import sys

CATEGORIES = ["✨ 新增", "⚡ 优化", "🐛 修复", "🗑 移除"]
VERSION = re.compile(r"^##\s+v?\d+(?:\.\d+)+\s*$")
SECTION = re.compile(r"^###\s+(.+?)\s*$")
ITEM = re.compile(r"^-\s+\S")
TAIL = re.compile(r"^##\s+(安装|说明)\s*$")
LEGACY_HEADLINE = re.compile(r"^-\s+🎉.+?🎉\s*$")
PLACEHOLDER = ("TODO", "待补", "xxx", "XXX")
# 这些词出现在正文里，说明写的是实现，不是用户能感知的事
DETAIL_WORDS = ("fun ", "class ", "JSON", "BuildConfig", "versionCode", "SharedPreferences")

MIN_ITEMS = 3
MAX_ITEMS = 12


def main() -> int:
    path = sys.argv[1] if len(sys.argv) > 1 else "RELEASE_NOTES.md"
    try:
        raw = open(path, encoding="utf-8").read()
    except OSError as exc:
        print(f"RELEASE_NOTES.md 不合规：\n  - 读不到文件：{exc}")
        return 1

    lines = [(i + 1, ln.strip()) for i, ln in enumerate(raw.splitlines()) if ln.strip()]
    if not lines:
        print("RELEASE_NOTES.md 不合规：\n  - 正文是空的")
        return 1

    errors: list[str] = []

    first_no, first = lines[0]
    if not VERSION.match(first):
        errors.append(f"第 {first_no} 行「{first[:24]}」不是版本标题，应写成 `## v2.3.0`")

    section: str | None = None
    seen: list[int] = []
    counts: dict[str, int] = {}
    total = 0
    mode = "body"
    install: list[str] = []
    note: list[str] = []

    for no, line in lines[1:]:
        tail = TAIL.match(line)
        if tail:
            mode = "install" if tail.group(1) == "安装" else "note"
            section = None
            continue

        if line.startswith("###"):
            matched = SECTION.match(line)
            name = matched.group(1) if matched else ""
            if name not in CATEGORIES:
                errors.append(
                    f"第 {no} 行分类「{name}」不在允许范围，"
                    f"只能是：{' / '.join(CATEGORIES)}"
                )
                section = None
                continue
            idx = CATEGORIES.index(name)
            if seen and idx <= seen[-1]:
                errors.append(
                    f"第 {no} 行分类「{name}」顺序不对，应依次为：{' → '.join(CATEGORIES)}"
                )
            seen.append(idx)
            counts[name] = 0
            section = name
            mode = "body"
            continue

        if mode == "install":
            install.append(line)
            continue
        if mode == "note":
            note.append(line)
            continue

        if ITEM.match(line):
            if LEGACY_HEADLINE.match(line):
                errors.append(f"第 {no} 行是旧的 `- 🎉…🎉` 摘要条目，改成分类下的普通条目")
                continue
            if section is None:
                errors.append(f"第 {no} 行条目不在任何分类下，前面要有 `### ✨ 新增` 这样的标题")
                continue
            counts[section] += 1
            total += 1
            continue

        if line.startswith("##") and not VERSION.match(line):
            errors.append(f"第 {no} 行「{line[:24]}」是不认识的标题，只允许 `## 安装` 与 `## 说明`")

    empty = [name for name, n in counts.items() if n == 0]
    if empty:
        errors.append(f"这些分类下面是空的：{'、'.join(empty)}")
    if not counts:
        errors.append("没有任何分类，至少要有一个 `### ✨ 新增` 这样的标题")
    if not MIN_ITEMS <= total <= MAX_ITEMS:
        errors.append(f"条目 {total} 条，要求 {MIN_ITEMS}–{MAX_ITEMS} 条")

    install_text = "\n".join(install)
    if not install:
        errors.append("缺 `## 安装` 段")
    else:
        if "覆盖安装" not in install_text:
            errors.append("`## 安装` 里要写明能否直接覆盖安装")
        if "Android" not in install_text:
            errors.append("`## 安装` 里要写明支持的 Android 版本")

    if not note:
        errors.append("缺 `## 说明` 段（免责声明）")
    elif "非官方项目" not in "\n".join(note):
        errors.append("`## 说明` 里要保留免责声明原文")

    for no, line in lines:
        for kw in DETAIL_WORDS:
            if kw in line:
                errors.append(f"第 {no} 行出现实现细节「{kw}」，用户看不懂，改成他能感知的结果")
                break
        for p in PLACEHOLDER:
            if p in line:
                errors.append(f"第 {no} 行含占位符「{line[:20]}」")
                break

    if errors:
        print("RELEASE_NOTES.md 不合规：")
        for e in errors:
            print(f"  - {e}")
        return 1

    summary = "、".join(f"{name} {n} 条" for name, n in counts.items())
    print(f"RELEASE_NOTES.md 通过校验（{summary}，共 {total} 条）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
