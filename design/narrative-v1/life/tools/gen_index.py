#!/usr/bin/env python3
"""Regenerate the appendix index in COMPANION_LIFE_ROUTINES.md from companion_life.json.

Usage (from repo root):
    .venv/bin/python design/narrative-v1/life/tools/gen_index.py
Writes only design/narrative-v1/life/COMPANION_LIFE_ROUTINES.md (between AUTO-INDEX markers).
"""
from __future__ import annotations

import json
from collections import Counter
from pathlib import Path

LIFE = Path(__file__).resolve().parent.parent
MD = LIFE / "COMPANION_LIFE_ROUTINES.md"
DATA = LIFE / "companion_life.json"
BEGIN, END = "<!-- AUTO-INDEX:BEGIN -->", "<!-- AUTO-INDEX:END -->"
SHORT = {"char.aria": "艾", "char.ember": "姆", "char.lyra": "莉"}


def flags_in(obj, out: set[str]):
    if isinstance(obj, dict):
        if obj.get("op") == "flag":
            out.add(obj["flag_id"])
        for v in obj.values():
            flags_in(v, out)
    elif isinstance(obj, list):
        for v in obj:
            flags_in(v, out)


def main() -> int:
    doc = json.loads(DATA.read_text(encoding="utf-8"))
    recs = doc["records"]
    pri = Counter(r["priority"] for r in recs)
    anims = {r["behavior"]["anim_ref"] for r in recs if r["behavior"]["anim_ref"]}
    audios = {r["behavior"]["audio_ref"] for r in recs if r["behavior"]["audio_ref"]}
    lines = [BEGIN, "", "## 附录 A：全部 `life.*` 记录索引（自动生成）", ""]
    lines.append(
        f"共 {len(recs)} 条；优先级 P0={pri['P0']} / P1={pri['P1']} / P2={pri['P2']}；"
        f"引用 {len(anims)} 个不同 `anim.*`、{len(audios)} 个不同 `audio.*`。"
        "同伴列：艾=艾莉娅，姆=艾姆柏，莉=莉拉。"
    )
    lines.append("")
    lines.append("| # | ID | 类别 | 同伴 | 标题 | 主道具 | 沉默/气泡 | 优先级 |")
    lines.append("|---|---|---|---|---|---|---|---|")
    for i, r in enumerate(recs, 1):
        b = r["behavior"]
        comps = "".join(SHORT[c] for c in r["applicable_companions"])
        prop = r["prop_usage"]["primary_prop_id"] or f"（{r['prop_usage']['prop_owner']}）"
        voice = "沉默" if b["prefers_silence"] else f"“{b['optional_bark_zh']}”"
        lines.append(f"| {i} | `{r['id']}` | {r['category']} | {comps} | {r['title_zh']} | `{prop}` | {voice} | {r['priority']} |")
    flags: set[str] = set()
    for r in recs:
        flags_in(r["state_predicates"], flags)
        flags_in(r["trigger_context"]["predicates"], flags)
    lines += ["", "## 附录 B：本文使用的本地旗标（自动生成，提议的只读信号）", ""]
    for f in sorted(flags):
        users = sum(1 for r in recs if f in json.dumps(r["trigger_context"], ensure_ascii=False) or f in json.dumps(r["state_predicates"], ensure_ascii=False))
        lines.append(f"- `{f}`（{users} 条记录使用）")
    lines += ["", END]
    text = MD.read_text(encoding="utf-8")
    head, _, rest = text.partition(BEGIN)
    _, _, tail = rest.partition(END)
    MD.write_text(head + "\n".join(lines) + tail, encoding="utf-8")
    print(f"index rows={len(recs)} flags={len(flags)} P0={pri['P0']} anims={len(anims)} audios={len(audios)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
