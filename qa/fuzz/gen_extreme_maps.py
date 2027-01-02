#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Lattice 极端星图 JSON 生成器（QA 用，无第三方依赖）。

生成 qa/fuzz/out/*.json，覆盖：
  chain_10k.json      10000 节点线性链（压力：拓扑/布局/ancestors）
  fan_5k.json         5000 个前置汇聚到 1 个节点（压力：单节点就绪度）
  cycle_bomb.json     1000 节点成环（验证 Kahn 断环兜底）
  dup_and_bad.json    重复 id / 自环 / 未知引用 / 缺 name（验证清洗规则）
  huge_strings.json   1MB 级 name 与 description（压力：解析与 UI）
  wrong_types.json    类型错乱：数字/布尔/null/嵌套乱塞（验证 optString 兜底）
  bom_array.json      顶层是数组 + BOM（验证兼容规则 8/9）
  malformed.json      截断的非法 JSON（验证明确报错）

用法：python gen_extreme_maps.py
"""
import json
import os
import sys

OUT_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "out")


def write(name, text):
    path = os.path.join(OUT_DIR, name)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)
    print(f"  {name:<22} {len(text.encode('utf-8'))/1024:>10.1f} KB")
    return path


def gen_chain(n=10000):
    nodes = [{"id": f"p-{i:05d}", "name": f"链式节点 {i}", "subject": "压力", "category": f"链段{i//500}"} for i in range(n)]
    prereqs = {f"p-{i:05d}": [f"p-{i-1:05d}"] for i in range(1, n)}
    return json.dumps({"format": "lattice-map", "version": 1, "title": "万节点链", "nodes": nodes, "prereqs": prereqs}, ensure_ascii=False)


def gen_fan(n=5000):
    nodes = [{"id": f"f-{i:05d}", "name": f"前置 {i}", "subject": "压力", "category": "扇入"} for i in range(n)]
    nodes.append({"id": "f-target", "name": "汇聚点", "subject": "压力", "category": "扇入"})
    prereqs = {"f-target": [f"f-{i:05d}" for i in range(n)]}
    return json.dumps({"format": "lattice-map", "version": 1, "title": "五千扇入", "nodes": nodes, "prereqs": prereqs}, ensure_ascii=False)


def gen_cycle(n=1000):
    nodes = [{"id": f"c-{i:04d}", "name": f"环节点 {i}", "subject": "压力", "category": "环"} for i in range(n)]
    prereqs = {f"c-{i:04d}": [f"c-{(i-1) % n:04d}"] for i in range(n)}
    return json.dumps({"format": "lattice-map", "version": 1, "title": "千节点环", "nodes": nodes, "prereqs": prereqs}, ensure_ascii=False)


def gen_dup_and_bad():
    nodes = [
        {"id": "dup", "name": "重复一"},
        {"id": "dup", "name": "重复二"},
        {"id": "self", "name": "自环"},
        {"name": "没有 id 的节点"},
        {"id": "no-name"},
        {"ref": "builtin:math-035", "category": "引用内置"},
        {"ref": "ghost-ref", "category": "幽灵引用"},
        "builtin:eng-012",
        {"id": "ok-1", "name": "正常节点", "description": "带描述的节点"},
    ]
    prereqs = {
        "self": ["self"],
        "ok-1": ["ghost-ref", "builtin:math-035"],
        "missing-target": ["ok-1"],
    }
    return json.dumps({"format": "lattice-map", "title": "脏数据", "nodes": nodes, "prereqs": prereqs}, ensure_ascii=False)


def gen_huge_strings():
    big_name = "很长的名字" * 40000  # ~240KB
    big_desc = "很长的描述。" * 60000  # ~420KB
    nodes = [
        {"id": "big-1", "name": big_name, "description": big_desc, "subject": "压力"},
        {"id": "big-2", "name": "正常节点", "subject": "压力", "note": "x" * 500000},
    ]
    return json.dumps({"format": "lattice-map", "title": "超大字符串", "nodes": nodes}, ensure_ascii=False)


def gen_wrong_types():
    nodes = [
        {"id": 12345, "name": 67890, "section": "not-a-number", "page": -3, "aid": "abc"},
        {"id": "n1", "name": None, "title": None, "durationSec": 1.5, "level": ["易"]},
        {"id": "n2", "name": {"nested": "object"}, "extra": {"deep": {"deeper": [1, 2, 3]}}},
        {"id": True, "name": False},
        {"id": "n3", "name": "正常", "videoUrl": 42, "duration": None},
    ]
    prereqs = {"n3": [12345, "n2", None, 42], "n2": "not-a-list"}
    return json.dumps({"format": "lattice-map", "title": "类型错乱", "nodes": nodes, "prereqs": prereqs}, ensure_ascii=False)


def gen_bom_array():
    inner = json.dumps([{"id": "arr-1", "name": "顶层数组节点"}], ensure_ascii=False)
    return "\ufeff" + inner


def gen_malformed():
    half = json.dumps({"format": "lattice-map", "title": "截断", "nodes": [{"id": "a-1", "name": "AA"}], "prereqs": {}}, ensure_ascii=False)
    return half[: len(half) // 2]


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    print("生成极端星图 JSON →", OUT_DIR)
    write("chain_10k.json", gen_chain())
    write("fan_5k.json", gen_fan())
    write("cycle_bomb.json", gen_cycle())
    write("dup_and_bad.json", gen_dup_and_bad())
    write("huge_strings.json", gen_huge_strings())
    write("wrong_types.json", gen_wrong_types())
    write("bom_array.json", gen_bom_array())
    write("malformed.json", gen_malformed())
    # 自检：除 malformed 外都必须是合法 JSON（bom_array 由 App 兜底去 BOM）
    for fn in ["chain_10k.json", "fan_5k.json", "cycle_bomb.json", "dup_and_bad.json",
               "huge_strings.json", "wrong_types.json"]:
        with open(os.path.join(OUT_DIR, fn), encoding="utf-8") as f:
            json.loads(f.read())
    with open(os.path.join(OUT_DIR, "bom_array.json"), encoding="utf-8-sig") as f:
        json.loads(f.read())
    try:
        with open(os.path.join(OUT_DIR, "malformed.json"), encoding="utf-8") as f:
            json.loads(f.read())
        print("警告：malformed.json 竟然是合法 JSON")
    except json.JSONDecodeError:
        print("自检通过：malformed.json 确实非法（预期行为）")
    print("自检通过：其余文件均为合法 JSON")


if __name__ == "__main__":
    sys.exit(main())
