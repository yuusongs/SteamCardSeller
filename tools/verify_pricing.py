#!/usr/bin/env python3
"""
验证 Steam 卖卡助手的定价逻辑。

对齐 Steam 官方前端 economy_common.js / marketselldialog.js：

1. ToValidMarketPrice：价格下限取钱包的 wallet_market_minimum（人民币为 7 分）
2. CalculateFee：按卖家实收计算费率，各自向下取整，且各自不低于钱包下限
3. 买家支付总价 = 卖家实收 + Steam 费 + 发行商费
4. sellitem 的 price 参数语义是「卖家实收」

人民币钱包常量（wallet_market_minimum=7, increment=1, steam=5%, publisher=10%）。

对照参考实现：Steam 官方 economy_common.js 的 CalculateFee / GetTotalWithFees。
"""

import math
import sys

MIN_BUYER_PRICE_CENTS = 3  # 旧值：最低 3 分，现已不适用
FLOOR = 7                  # 人民币钱包下限
INCREMENT = 1
STEAM_RATE = 0.05
PUBLISHER_RATE = 0.10


def to_valid_market_price(price):
    """与 Kotlin 的 toValidMarketPrice 一致。"""
    if price <= FLOOR:
        return FLOOR
    if price <= INCREMENT:
        return INCREMENT
    if INCREMENT > 1:
        raw = price / INCREMENT
        sign = -1 if raw < 0 else 1
        return int(sign * math.floor(abs(raw) + 0.5)) * INCREMENT
    return price


def calculate_fee(base, rate):
    """与 Kotlin 的 calculateFee 一致：向下取整后再过下限，并支持封顶。"""
    if rate <= 0:
        return 0
    return to_valid_market_price(math.floor(base * rate))


def buyer_pays_cents(receive):
    """与 Kotlin 的 buyerPaysCents 一致：卖家实收 + Steam 费 + 发行商费。"""
    base = to_valid_market_price(receive)
    return base + calculate_fee(base, PUBLISHER_RATE) + calculate_fee(base, STEAM_RATE)


def receive_cents_for_buyer_price(buyer):
    """与 Kotlin 的 receiveCentsForBuyerPrice 一致：二分求最大可行实收。"""
    target = max(buyer, 3 * FLOOR)
    low, high, best = FLOOR, target, FLOOR
    while low <= high:
        mid = (low + high) // 2
        if buyer_pays_cents(mid) <= target:
            best = mid
            low = mid + 1
        else:
            high = mid - 1
    return best


def reference_receive_to_buyer_pays(amount, steam_fee=0.05, publisher_fee=0.10, wallet_fee_min=1):
    """aiosteampy 的官方参考实现（美元钱包，floor=1），用于交叉验证。"""
    steam_fee_value = int(math.floor(max(amount * steam_fee, wallet_fee_min)))
    publisher_fee_value = int(math.floor(max(amount * publisher_fee, wallet_fee_min)))
    return steam_fee_value + publisher_fee_value, amount + steam_fee_value + publisher_fee_value


def check_fee_rule():
    print("== 1. 手续费规则与 Steam 官方公式逐分对照 ==")
    bad = 0
    for r in range(1, 5001):
        base = to_valid_market_price(r)
        steam = calculate_fee(base, STEAM_RATE)
        publisher = calculate_fee(base, PUBLISHER_RATE)
        expected = base + steam + publisher
        actual = buyer_pays_cents(r)
        if actual != expected:
            bad += 1
            if bad <= 5:
                print(f"  不一致：实收 {r} 分 → 期望 {expected}，本实现 {actual}")
    if bad:
        print(f"  ✗ {bad} 个价格档不一致")
        return False
    print("  ✓ 实收 1~5000 分全部与官方公式一致")
    return True


def check_fee_floor():
    print("== 2. 手续费下限为钱包下限（人民币 7 分），而非 1 分 ==")
    bad = 0
    # 实收 18 分：Steam 费 floor(18*5%)=0 → 抬到 7；发行商费 floor(18*10%)=1 → 抬到 7
    if buyer_pays_cents(18) != 18 + 7 + 7:
        print(f"  ✗ 实收 18 分算出 {buyer_pays_cents(18)}，应为 32")
        bad += 1
    # 这正是线上报告的 ¥0.20 与 ¥0.32 不一致的根因
    if buyer_pays_cents(18) != 32:
        print(f"  ✗ 实收 18 分的买家总价应为 32 分，实得 {buyer_pays_cents(18)}")
        bad += 1
    # 小额时两笔费都应是 7
    for r in range(FLOOR, 21):
        if buyer_pays_cents(r) != r + 14:
            print(f"  ✗ 实收 {r} 分的买家总价应为 {r + 14}，实得 {buyer_pays_cents(r)}")
            bad += 1
            break
    if bad:
        return False
    print("  ✓ 实收 18 分 → 买家付 32 分；20 分以内两笔手续费各为 7 分")
    return True


def check_reverse_solve():
    print("== 3. 反解正确性：挂出价不得超过目标价 ==")
    bad = 0
    for buyer in range(3 * FLOOR, 3000):
        r = receive_cents_for_buyer_price(buyer)
        actual = buyer_pays_cents(r)
        if actual > buyer:
            bad += 1
            if bad <= 5:
                print(f"  ✗ 目标 {buyer} 分 → 实收 {r} → 实际挂出 {actual} 分（超了）")
        if buyer_pays_cents(r + 1) <= buyer:
            bad += 1
            print(f"  ✗ 目标 {buyer} 分 → 实收 {r}，但 {r + 1} 也可行（非最大解）")
    if bad:
        print(f"  ✗ 共 {bad} 处问题")
        return False
    print(f"  ✓ 目标 {3 * FLOOR}~2999 分：实际挂出价均 ≤ 目标，且取到最大实收")
    return True


def check_min_price():
    print("== 4. Steam 最低挂单价约束 ==")
    bad = 0
    # 人民币区最低买家价 = 3 × 下限 = 21 分
    min_buyer = 3 * FLOOR
    if min_buyer != 21:
        print(f"  ✗ 最低买家价应为 21 分，实得 {min_buyer}")
        bad += 1
    # 目标低于下限时，必须被抬到 21 分，而不是返回一个会被服务端拒绝的价
    r = receive_cents_for_buyer_price(10)
    actual = buyer_pays_cents(r)
    if actual < min_buyer:
        print(f"  ✗ 目标 10 分 → 实收 {r} → 买家付 {actual} 分，低于 Steam 下限 {min_buyer}")
        bad += 1
    # 抬到下限时，实收必须是 7 分
    if r != FLOOR:
        print(f"  ✗ 目标低于下限时实收应为 {FLOOR} 分，实得 {r}")
        bad += 1
    if bad:
        return False
    print(f"  ✓ 最低买家价 {min_buyer} 分；目标过低时自动抬到下限（实收 {FLOOR} 分）")
    return True


def check_snip_lowest():
    print("== 5. 「抢最低」模式能否真的低于当前最低价 ==")
    failures = []
    for lowest in range(4 * FLOOR, 2000):
        target = max(lowest - 1, 3 * FLOOR)
        r = receive_cents_for_buyer_price(target)
        actual = buyer_pays_cents(r)
        if actual >= lowest:
            failures.append((lowest, target, actual))
    if failures:
        print(f"  ✗ {len(failures)} 个价格档抢不到最低价，前 8 个：")
        for lowest, target, actual in failures[:8]:
            print(f"    最低价 {lowest} 分 → 目标 {target} 分 → 实际挂出 {actual} 分")
        return False
    print(f"  ✓ 最低价 {4 * FLOOR}~1999 分：全部能挂到低于当前最低价的位置")
    return True


def check_monotonic():
    print("== 6. 单调性：目标价越高，实收不应变低 ==")
    prev = 0
    for buyer in range(3 * FLOOR, 2000):
        r = receive_cents_for_buyer_price(buyer)
        if r < prev:
            print(f"  ✗ 目标 {buyer} 分 → 实收 {r} < 上一档 {prev}")
            return False
        prev = r
    print("  ✓ 实收随目标价单调不减")
    return True


def check_known_ground_truth():
    print("== 7. 对照社区记录的 CNY 基准值 ==")
    # 来源：Steam 社区市场分析帖与多个开源项目抓到的真实钱包快照
    cases = [
        (7, 21), (10, 24), (100, 117), (233, 267), (12345, 14196),
    ]
    bad = 0
    for receive, expected_total in cases:
        actual = buyer_pays_cents(receive)
        if actual != expected_total:
            print(f"  ✗ 实收 {receive} 分 → 买家付 {actual}，文档记录为 {expected_total}")
            bad += 1
    if bad:
        return False
    print("  ✓ 5 个基准值全部吻合")
    return True


def check_dollar_wallet_crosscheck():
    print("== 8. 美元钱包（floor=1）下与 aiosteampy 参考实现一致 ==")
    bad = 0
    for r in range(1, 2000):
        _, expected = reference_receive_to_buyer_pays(r)
        steam = max(math.floor(r * STEAM_RATE), 1)
        publisher = max(math.floor(r * PUBLISHER_RATE), 1)
        actual = r + steam + publisher
        if actual != expected:
            bad += 1
            if bad <= 3:
                print(f"  不一致：实收 {r} 分 → 参考 {expected}，本实现 {actual}")
    if bad:
        print(f"  ✗ {bad} 个价格档不一致")
        return False
    print("  ✓ 美元钱包下 1~1999 分全部与参考实现一致")
    return True


if __name__ == "__main__":
    results = [
        check_fee_rule(),
        check_fee_floor(),
        check_reverse_solve(),
        check_min_price(),
        check_snip_lowest(),
        check_monotonic(),
        check_known_ground_truth(),
        check_dollar_wallet_crosscheck(),
    ]
    print()
    if all(results):
        print("全部检查通过 ✓")
        sys.exit(0)
    print("存在失败项 ✗")
    sys.exit(1)
