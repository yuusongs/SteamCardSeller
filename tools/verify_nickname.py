#!/usr/bin/env python3
"""
回归检查：昵称位不得显示账户名。

背景（v1.0.0 / v1.0.1 的 bug）：
    扫码登录后，如果抓取社区昵称失败（离线、关闭代理），昵称位置会显示成
    「账户名」（Steam 登录标识），而不是社区昵称（persona name）。

    根因是三处回退链把 accountName（登录名）当成了 nickname（昵称）使用：
      1. loadProfile() 的 displayName 回退
      2. persistCurrentAccount() 的 knownNickname 回退（并写进磁盘）
      3. showMain() 直接用 accountName 填昵称位

    Steam 的两个概念：
      - accountName：登录用的账号名，账密登录要填它，不可改
      - nickname  ：社区昵称（persona name），Steam 社区显示的就是它，可改

检查方式：剥掉注释后，在单个表达式内查找 accountName，
避免跨行误报和「注释里提到 accountName」被算成问题。
"""

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MAIN = ROOT / "app/src/main/java/com/yuusongs/steamcardseller/MainActivity.kt"
STORE = ROOT / "app/src/main/java/com/yuusongs/steamcardseller/AccountStore.kt"

# 允许出现 accountName 的场景（剥离注释后匹配）
ALLOWED = [
    "accountName = account.accountName",
    "accountName = tokens.accountName",
    "accountName = accountName",
    "accountName = accountName,",
    "putString(\"accountName\"",
    "remove(\"accountName\")",
    # 登记到脱敏器：账号名是「要被抹掉的值」，不是拿来当昵称显示。
    # 这一处必须保留，缺了它账号名反而会以明文落进诊断日志。
    "values.add(accountName)",
    "result.accountName",
    "expectedAccount.ifBlank { result.accountName }",
    "account.nickname.trim() == account.accountName.trim()",
    "loginName = account.accountName.trim()",
    "nickname == loginName",
    "val accountName: String",
    "accountName: String,",
    "getString(\"accountName\"",
    "put(\"accountName\"",
    "account.accountName",
    "private var accountName",
]


def strip_comments(src: str) -> str:
    """去掉行注释与块注释，但保留行号结构。"""
    out = []
    in_block = False
    for line in src.split("\n"):
        cleaned = []
        i = 0
        in_str = False
        quote = ""
        while i < len(line):
            if in_block:
                if line.startswith("*/", i):
                    in_block = False
                    i += 2
                else:
                    i += 1
                continue
            if not in_str and line.startswith("//", i):
                break
            if not in_str and line.startswith("/*", i):
                in_block = True
                i += 2
                continue
            ch = line[i]
            if in_str:
                cleaned.append(ch)
                if ch == "\\":
                    if i + 1 < len(line):
                        cleaned.append(line[i + 1])
                        i += 2
                        continue
                elif ch == quote:
                    in_str = False
            else:
                if ch in "\"'":
                    in_str = True
                    quote = ch
                cleaned.append(ch)
            i += 1
        out.append("".join(cleaned))
    return "\n".join(out)


def main() -> int:
    failures = []
    main_raw = MAIN.read_text(encoding="utf-8")
    store_raw = STORE.read_text(encoding="utf-8")
    main_src = strip_comments(main_raw)
    store_src = strip_comments(store_raw)

    print("== 1. 昵称回退链不得包含 accountName ==")
    # 按 Elvis 链（?:）逐段收集：表达式形如 X = a ?: b ?: c，
    # 结束于不再以 ?: 开头的新行。
    for var in ("displayName", "knownNickname"):
        lines = main_src.split("\n")
        m = re.search(rf"\b{var}\b\s*=", main_src)
        if not m:
            failures.append(f"✗ 找不到 {var} 的赋值表达式")
            print(f"  ✗ 找不到 {var} 的赋值表达式")
            continue
        start_line = main_src[: m.start()].count("\n")
        segments = []
        current = lines[start_line]
        idx = start_line
        # 收集本行 + 后续以 ?: 开头的续行
        while True:
            segments.append(current)
            nxt = lines[idx + 1] if idx + 1 < len(lines) else ""
            if nxt.strip().startswith("?:"):
                current = nxt
                idx += 1
            else:
                break
        expr = "\n".join(segments)
        if "accountName" in expr:
            failures.append(f"✗ {var} 的表达式里出现 accountName（第 {start_line + 1} 行）")
            print(f"  ✗ {var} 的表达式里出现 accountName（第 {start_line + 1} 行）:")
            print("      " + expr.strip().replace("\n", "\n      "))
        else:
            print(f"  ✓ {var} 的表达式不含 accountName（第 {start_line + 1} 行）")

    print()
    print("== 2. 昵称显示位不得直接赋 accountName ==")
    for target in ("nicknameText.text", "profileNickname.text"):
        hits = [
            i
            for i, line in enumerate(main_src.split("\n"), 1)
            if re.search(rf"{re.escape(target)}\s*=\s*[^;]*accountName", line)
        ]
        if hits:
            failures.append(f"✗ {target} 直接使用了 accountName（第 {hits} 行）")
            print(f"  ✗ {target} 直接使用了 accountName（第 {hits} 行）")
        else:
            print(f"  ✓ {target} 未直接使用 accountName")

    print()
    print("== 3. nickname 落库不得以 accountName 兜底 ==")
    m = re.search(r"nickname\s*=\s*([^,\n]*)", main_src)
    if m and "accountName" in m.group(1):
        failures.append("✗ nickname 落库时用 accountName 兜底")
        print(f"  ✗ nickname 落库时用 accountName 兜底: {m.group(1).strip()}")
    else:
        print("  ✓ nickname 落库不以 accountName 兜底")

    print()
    print("== 4. accountName 的每一处用法是否合法 ==")
    bad = 0
    for src, path in ((main_src, MAIN.name), (store_src, STORE.name)):
        for i, line in enumerate(src.split("\n"), 1):
            if "accountName" not in line:
                continue
            if any(ctx in line for ctx in ALLOWED):
                continue
            if re.match(r"^\s*accountName\s*=", line):
                continue
            failures.append(f"✗ {path} 第 {i} 行 accountName 用法可疑：{line.strip()}")
            print(f"  ✗ {path} 第 {i} 行：{line.strip()}")
            bad += 1
    if not bad:
        print("  ✓ 所有 accountName 用法合法（均为存储、登录流程或脏数据比对）")

    print()
    print("== 5. 脏数据清理与防线存在 ==")
    checks = [
        ("AccountStore 提供 purgeAccountNameAsNickname", "purgeAccountNameAsNickname" in store_src),
        ("启动时调用了清理", "purgeAccountNameAsNickname()" in main_src),
        ("加载账号时丢弃脏记录", "account.nickname.trim() == account.accountName.trim()" in main_src),
        ("昵称回写有 null 兜底", "?: accountStore.getCurrentAccount()" in main_src),
    ]
    for desc, ok in checks:
        print(f"  {'✓' if ok else '✗'} {desc}")
        if not ok:
            failures.append(f"✗ {desc}")

    print()
    if failures:
        print(f"发现 {len(failures)} 处问题 ✗")
        for f in failures:
            print("  " + f)
        return 1
    print("全部检查通过 ✓")
    return 0


if __name__ == "__main__":
    sys.exit(main())
