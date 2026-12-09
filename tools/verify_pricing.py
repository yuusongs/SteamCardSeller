#!/usr/bin/env python3
"""
验证 Steam 卖卡助手的新定价逻辑。

覆盖三件事：
1. 手续费规则与 Steam 官方前端一致（5% + 10%，各最低 1 分，各自向下取整）
2. receiveCentsForBuyerPrice 的二分反解正确：挂出价永远不高于目标价
3. 「抢最低」模式确实能挂到比当前最低价更低的位置

对照参考实现：aiosteampy 的 calc_market_listing_fee / receive_to_buyer_pays。
"""

import math
import sys

MIN_BUYER_PRICE_CENTS = 3


def steam_fee_cents(receive: int) -> int:
    """与 Kotlin 的 steamFeeCents 一致：平台费 5% + 发行商费 10%，各最低 1 分。"""
    return max(receive * 5 // 100, 1) + max(receive * 10 // 100, 1)


def buyer_pays_cents(receive: int) -> int:
    return receive + steam_fee_cents(receive)


def receive_cents_for_buyer_price(buyer: int) -> int:
    """与 Kotlin 的 receiveCentsForBuyerPrice 一致：二分求最大可行实收。"""
    if buyer < MIN_BUYER_PRICE_CENTS:
        return 1
    low, high, best = 1, buyer, 1
    while low <= high:
        mid = (low + high) // 2
        if buyer_pays_cents(mid) <= buyer:
            best = mid
            low = mid + 1
        else:
            high = mid - 1
    return best


def reference_receive_to_buyer_pays(amount, steam_fee=0.05, publisher_fee=0.10, wallet_fee_min=1):
    """aiosteampy 的官方参考实现，用于交叉验证。"""
    steam_fee_value = int(math.floor(max(amount * steam_fee, wallet_fee_min)))
    publisher_fee_value = int(math.floor(max(amount * publisher_fee, wallet_fee_min)))
    return steam_fee_value + publisher_fee_value, amount + steam_fee_value + publisher_fee_value


def check_fee_rule():
    print("== 1. 手续费规则与官方参考实现逐分对照 ==")
    bad = 0
    for r in range(1, 5001):
        _, expected_buyer = reference_receive_to_buyer_pays(r)
        actual = buyer_pays_cents(r)
        if actual != expected_buyer:
            bad += 1
            if bad <= 5:
                print(f"  不一致：实收 {r} 分 → 官方 {expected_buyer}，本实现 {actual}")
    if bad:
        print(f"  ✗ {bad} 个价格档不一致")
        return False
    print("  ✓ 实收 1~5000 分全部与官方一致")
    return True


def check_reverse_solve():
    print("== 2. 反解正确性：挂出价不得超过目标价 ==")
    bad = 0
    for buyer in range(MIN_BUYER_PRICE_CENTS, 3000):
        r = receive_cents_for_buyer_price(buyer)
        actual = buyer_pays_cents(r)
        if actual > buyer:
            bad += 1
            if bad <= 5:
                print(f"  ✗ 目标 {buyer} 分 → 实收 {r} → 实际挂出 {actual} 分（超了）")
        # 同时校验最大性：再往上加 1 分就应当超出目标
        if buyer_pays_cents(r + 1) <= buyer:
            bad += 1
            print(f"  ✗ 目标 {buyer} 分 → 实收 {r}，但 {r + 1} 也可行（非最大解）")
    if bad:
        print(f"  ✗ 共 {bad} 处问题")
        return False
    print("  ✓ 目标 3~2999 分：实际挂出价均 ≤ 目标，且取到最大实收")
    return True


def check_snip_lowest():
    print("== 3. 「抢最低」模式能否真的低于当前最低价 ==")
    failures = []
    for lowest in range(4, 2000):
        target = max(lowest - 1, MIN_BUYER_PRICE_CENTS)
        r = receive_cents_for_buyer_price(target)
        actual = buyer_pays_cents(r)
        if actual >= lowest:
            failures.append((lowest, target, actual))
    if failures:
        print(f"  ✗ {len(failures)} 个价格档抢不到最低价，前 8 个：")
        for lowest, target, actual in failures[:8]:
            print(f"    最低价 {lowest} 分 → 目标 {target} 分 → 实际挂出 {actual} 分")
        return False
    print("  ✓ 最低价 4~1999 分：全部能挂到低于当前最低价的位置")
    return True


def check_monotonic():
    print("== 4. 单调性：目标价越高，实收不应变低 ==")
    prev = 0
    for buyer in range(MIN_BUYER_PRICE_CENTS, 2000):
        r = receive_cents_for_buyer_price(buyer)
        if r < prev:
            print(f"  ✗ 目标 {buyer} 分 → 实收 {r} < 上一档 {prev}")
            return False
        prev = r
    print("  ✓ 实收随目标价单调不减")
    return True


def check_min_price():
    print("== 5. 最低可挂价约束 ==")
    r = receive_cents_for_buyer_price(MIN_BUYER_PRICE_CENTS)
    actual = buyer_pays_cents(r)
    if actual > MIN_BUYER_PRICE_CENTS:
        print(f"  ✗ 目标最低 {MIN_BUYER_PRICE_CENTS} 分 → 实际挂出 {actual} 分，超出 Steam 最低价")
        return False
    print(f"  ✓ 目标 {MIN_BUYER_PRICE_CENTS} 分 → 实收 {r} 分 → 实际挂出 {actual} 分（符合 Steam 最低价）")
    return True


if __name__ == "__main__":
    results = [
        check_fee_rule(),
        check_reverse_solve(),
        check_snip_lowest(),
        check_monotonic(),
        check_min_price(),
    ]
    print()
    if all(results):
        print("全部检查通过 ✓")
        sys.exit(0)
    print("存在失败项 ✗")
    sys.exit(1)
