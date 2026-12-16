# -*- coding: utf-8 -*-
"""Deterministic builder for the shared dialogue bank (owner: @dialogue-designer).

Reads the authored source modules in this directory and emits schema-valid
`dialogue_event.schema.json` collections one level up:

    design/narrative-v1/dialogue/aria_lines.json
    design/narrative-v1/dialogue/ember_lines.json
    design/narrative-v1/dialogue/lyra_lines.json
    design/narrative-v1/dialogue/multi_turn_scenes.json

Rules enforced here (fail loudly, never silently drop authored content):
  * ids unique; every line distinct after punctuation/whitespace normalisation (no parameter swaps)
  * banned assistant phrases / honorific "您" rejected
  * every dependency / quest_ref_id must exist in the on-disk corpus (strict refs)
  * anim_ref / audio_ref are bound only when the id exists on disk in animations/ or audio/;
    otherwise they are emitted as null and reported (zero broken refs at every milestone)

Usage (repo root):  .venv/bin/python design/narrative-v1/dialogue/src/build_dialogue_bank.py
Standard library only.
"""
from __future__ import annotations

import importlib.util
import json
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
DIALOGUE_DIR = HERE.parent
DESIGN_ROOT = DIALOGUE_DIR.parent
COMPANIONS = ("aria", "ember", "lyra")
CHAR = {c: f"char.{c}" for c in COMPANIONS}

EMOTIONS = {
    "calm", "warm", "curious", "dry_amused", "teasing", "focused", "cautious", "stubborn", "uneasy",
    "frustrated", "hurt", "apologetic", "awed", "alarmed", "grieving", "relieved", "tender", "guarded",
    "quiet_companionable", "honestly_uncertain",
}
INTENTS = {
    "inform_fact", "admit_uncertainty", "gentle_disagreement", "revise_plan", "warm_banter", "quiet_presence",
    "quest_beat", "lore_discussion", "boundary_expression", "apology_or_repair", "affection_or_romance",
    "friendship_affirmation", "combat_callout", "rescue_urgency", "grief_or_memorial", "camp_routine",
    "player_interaction_reply",
}
STAGES = {
    "stranger", "acquaintance", "field_partner", "trusted_confidant", "lifelong_friend", "mutual_interest",
    "committed_partner", "estranged", "reconciled",
}
ROMANCE_STATES = {
    "friendship_only", "uncertain_signal", "mutual_interest", "committed_romance", "refused_enduring_friendship",
    "separated", "awkward_reunion", "reconciled_romance", "disabled_by_player",
}
CTX_MIN = {
    "greeting": 8, "camp_idle": 10, "travel_ambient": 12, "humor": 10, "awkward_pause": 6, "apology": 7,
    "combat_callout": 10, "rescue": 8, "uncertainty": 10, "verified_fact": 6, "disagreement": 8,
    "revise_plan": 6, "player_refusal_grace": 8, "boundary": 5, "friendship": 8, "romance_private": 5,
    "silence": 8, "grief": 5, "lore": 5, "pair_banter": 6, "player_build": 6, "interaction_reply": 6,
    "memory_callback": 5, "slice": 4,
}
WHEN_PRED = {
    "rain": {"op": "weather", "condition": "rain"},
    "thunder": {"op": "weather", "condition": "thunder"},
    "snow": {"op": "weather", "condition": "snow"},
    "clear": {"op": "weather", "condition": "clear"},
    "dawn": {"op": "time_of_day", "window": "dawn"},
    "day": {"op": "time_of_day", "window": "day"},
    "dusk": {"op": "time_of_day", "window": "dusk"},
    "night": {"op": "time_of_day", "window": "night"},
    "midnight": {"op": "time_of_day", "window": "midnight"},
    "nether": {"op": "dimension_is", "dimension": "minecraft:the_nether"},
    "end": {"op": "dimension_is", "dimension": "minecraft:the_end"},
}
AUTHOR_ONLY_SECRETS = (
    "world.secret.rift_true_cause",
    "world.secret.second_drift_trigger",
    "world.secret.sealer_faction_purge",
    "world.secret.aria_father_redaction",
    "world.secret.ember_hometown_conduit",
    "world.secret.lyra_thirteenth_observer",
    "world.secret.atlas_blindspot_failsafe",
)
# Reveal flag -> secret that becomes speakable once the flag is set in this save.
REVEAL_UNLOCKS = {
    "flag.aria.corin_truth_faced": "world.secret.aria_father_redaction",
    "flag.world.corin_redaction_proven": "world.secret.aria_father_redaction",
    "flag.world.ashforge_conduit_proven": "world.secret.ember_hometown_conduit",
    "flag.ember.conduit_load_shed": "world.secret.ember_hometown_conduit",
    "flag.world.lyra_identity_revealed": "world.secret.lyra_thirteenth_observer",
    "flag.lyra.atlas_failsafe_rewritten": "world.secret.atlas_blindspot_failsafe",
    "flag.world.rift_true_cause_revealed": "world.secret.rift_true_cause",
    "flag.world.second_drift_cause_revealed": "world.secret.second_drift_trigger",
    "flag.world.sealer_purge_exposed": "world.secret.sealer_faction_purge",
}
BANNED = (
    "很高兴为您服务", "好的，我明白了", "还有什么可以帮您", "还有什么可以帮你", "作为一个AI", "作为AI",
    "希望这对你有帮助", "请随时告诉我", "这是一个很好的问题", "当然可以！", "没问题！我来帮你", "我理解你的感受",
    "让我们一起加油", "总而言之", "您", "本天才", "爆炸就是艺术", "凡人", "宿命早已注定", "以星辰之名",
)

# ---------------------------------------------------------------------------------------------
# Presentation hooks: proposed bindings to the frozen Wave 4 registries (board #54 audio, #57 anim).
# Bound only if present on disk at build time.
# ---------------------------------------------------------------------------------------------
ANIM_DEFAULT = {
    "greeting": {"aria": "anim.aria.dry_chuckle_nod", "ember": "anim.ember.goggles_push_up", "lyra": "anim.lyra.hat_brim_tilt_listen"},
    "camp_idle": {"aria": "anim.aria.campfire_pour_tea", "ember": "anim.ember.lantern_clean_soot", "lyra": "anim.lyra.preheat_two_mugs"},
    "travel_ambient": {"aria": "anim.aria.walk_measured_stride", "ember": "anim.ember.walk_springy_cadence", "lyra": "anim.lyra.walk_poised_glide"},
    "humor": {"aria": "anim.aria.dry_chuckle_nod", "ember": "anim.ember.adjust_lantern_bail", "lyra": "anim.lyra.mug_slide_polite_gap"},
    "awkward_pause": {"aria": "anim.aria.dialogue_attentive_lean", "ember": "anim.ember.hand_pause_half_inch", "lyra": "anim.lyra.crystal_dim_flinch"},
    "apology": {"aria": "anim.aria.pass_map_sheet", "ember": "anim.ember.goggles_remove_table", "lyra": "anim.lyra.atlas_turn_facedown"},
    "combat_callout": {c: "anim.shared.combat_brace_alert" for c in COMPANIONS},
    "rescue": {c: "anim.shared.downed_kneel_signal" for c in COMPANIONS},
    "uncertainty": {"aria": "anim.aria.ai_tool_think_satchel", "ember": "anim.ember.ai_tool_think_caliper", "lyra": "anim.lyra.ai_tool_think_crystal"},
    "verified_fact": {"aria": "anim.aria.unfold_field_map", "ember": "anim.ember.goggles_caliper_measure", "lyra": "anim.lyra.crystal_scan_low"},
    "disagreement": {c: "anim.shared.breath_exhale_disagree" for c in COMPANIONS},
    "revise_plan": {"aria": "anim.aria.circle_map_charcoal", "ember": "anim.ember.wrench_tap_check", "lyra": "anim.lyra.atlas_auto_write_pause"},
    "player_refusal_grace": {c: "anim.shared.polite_step_back_camp" for c in COMPANIONS},
    "boundary": {"aria": "anim.aria.touch_star_clasp", "ember": "anim.ember.goggles_push_up", "lyra": "anim.lyra.mug_slide_polite_gap"},
    "friendship": {"aria": "anim.aria.slide_tin_box_seeds", "ember": "anim.ember.chestnut_pass", "lyra": "anim.lyra.preheat_two_mugs"},
    "romance_private": {"aria": "anim.aria.sleeve_tug_gentle", "ember": "anim.ember.hand_pause_half_inch", "lyra": "anim.lyra.hat_brim_tilt_listen"},
    "silence": {c: "anim.shared.ai_silence_companion_present" for c in COMPANIONS},
    "grief": {c: "anim.shared.camp_homecoming_pause" for c in COMPANIONS},
    "lore": {"aria": "anim.aria.unfold_field_map", "ember": "anim.ember.wrench_tap_check", "lyra": "anim.lyra.inspect_atlas_frost"},
    "pair_banter": {"aria": "anim.aria.dry_chuckle_nod", "ember": "anim.ember.goggles_push_up", "lyra": "anim.lyra.hat_brim_tilt_listen"},
    "player_build": {"aria": "anim.aria.check_compass", "ember": "anim.ember.wrench_tap_check", "lyra": "anim.lyra.crystal_scan_low"},
    "interaction_reply": {"aria": "anim.aria.slide_tin_box_seeds", "ember": "anim.ember.chestnut_pass", "lyra": "anim.lyra.mug_slide_polite_gap"},
    "memory_callback": {"aria": "anim.aria.check_compass", "ember": "anim.ember.goggles_push_up", "lyra": "anim.lyra.atlas_turn_facedown"},
    "slice": {"aria": "anim.aria.unfold_field_map", "ember": "anim.ember.goggles_pull_down", "lyra": "anim.lyra.crystal_scan_low"},
}
AUDIO_DEFAULT = {
    "greeting": {"aria": "audio.voice.aria.listening_hum", "ember": "audio.sfx.ember_goggles_click", "lyra": "audio.voice.lyra.contemplative_hum"},
    "camp_idle": {"aria": "audio.sfx.tin_lid_slide", "ember": "audio.sfx.ember_lantern_clink", "lyra": "audio.sfx.tin_mug_clink_warm"},
    "travel_ambient": {c: "audio.amb.overworld_breeze_grass" for c in COMPANIONS},
    "humor": {"aria": "audio.voice.aria.dry_chuckle", "ember": "audio.voice.ember.amused_chuckle", "lyra": "audio.voice.lyra.soft_chuckle"},
    "awkward_pause": {"aria": "audio.sfx.parchment_fold_tense", "ember": "audio.voice.ember.wrench_breath_intake", "lyra": "audio.voice.lyra.memory_chill_intake"},
    "apology": {"aria": "audio.sfx.parchment_smooth", "ember": "audio.sfx.ember_goggles_click", "lyra": "audio.sfx.atlas_leather_close"},
    "combat_callout": {c: "audio.voice.shared.combat_alert_intake" for c in COMPANIONS},
    "rescue": {c: "audio.sfx.downed_beacon_pulse" for c in COMPANIONS},
    "uncertainty": {"aria": "audio.sfx.brass_compass_tick", "ember": "audio.sfx.ember_wrench_ping", "lyra": "audio.sfx.atlas_frost_ink_bloom"},
    "verified_fact": {"aria": "audio.sfx.parchment_unfold", "ember": "audio.sfx.ember_wrench_ping", "lyra": "audio.sfx.lyra_crystal_hum_soft"},
    "disagreement": {"aria": "audio.voice.aria.disagreement_breath", "ember": "audio.voice.ember.wrench_breath_intake", "lyra": "audio.voice.lyra.contemplative_hum"},
    "revise_plan": {"aria": "audio.sfx.parchment_smooth", "ember": "audio.sfx.ember_wrench_ping", "lyra": "audio.sfx.charcoal_rubbing_stone"},
    "player_refusal_grace": {c: "audio.sfx.boot_yield_step_soft" for c in COMPANIONS},
    "boundary": {c: None for c in COMPANIONS},
    "friendship": {"aria": "audio.sfx.tin_lid_slide", "ember": "audio.voice.ember.workshop_hum_fourbeat", "lyra": "audio.sfx.tin_mug_clink_warm"},
    "romance_private": {c: None for c in COMPANIONS},
    "silence": {c: "audio.voice.shared.companionable_silence_beat" for c in COMPANIONS},
    "grief": {c: "audio.motif.quiet_remembrance" for c in COMPANIONS},
    "lore": {"aria": "audio.sfx.parchment_unfold", "ember": "audio.sfx.ember_wrench_ping", "lyra": "audio.sfx.atlas_leather_close"},
    "pair_banter": {"aria": "audio.voice.aria.dry_chuckle", "ember": "audio.voice.ember.amused_chuckle", "lyra": "audio.voice.lyra.soft_chuckle"},
    "player_build": {"aria": "audio.sfx.brass_compass_tick", "ember": "audio.sfx.ember_wrench_ping", "lyra": "audio.sfx.lyra_crystal_hum_soft"},
    "interaction_reply": {"aria": "audio.sfx.tin_lid_slide", "ember": "audio.sfx.ember_lantern_clink", "lyra": "audio.sfx.tin_mug_clink_warm"},
    "memory_callback": {c: "audio.motif.memory_callback_echo" for c in COMPANIONS},
    "slice": {c: None for c in COMPANIONS},
}
SLICE_HOOKS = {
    "slice_first_contact": ("anim.shared.hold_resonance_crystal", "audio.sfx.crystal_chime_contact"),
    "slice_recruit_accept": ({"aria": "anim.aria.pass_map_sheet", "ember": "anim.ember.adjust_lantern_bail", "lyra": "anim.lyra.atlas_auto_write_pause"},
                             {"aria": "audio.sfx.parchment_unfold", "ember": "audio.sfx.ember_lantern_clink", "lyra": "audio.sfx.atlas_frost_ink_bloom"}),
    "slice_relic_unverified": ("anim.shared.relic_inspect_empirical", "audio.sfx.relic_anomaly_ping"),
    "slice_rescue_callout": ("anim.shared.rescue_stabilize_hold", "audio.sfx.rescue_channel_tick"),
    "slice_memory_callback": ("anim.aria.check_compass", "audio.motif.memory_callback_echo"),
}
AMB_FOR_WHEN = {"rain": "audio.amb.campfire_rain_silence", "thunder": "audio.amb.campfire_rain_silence",
                "nether": "audio.amb.nether_basalt_hum", "end": "audio.amb.end_windless_silence"}

PURPOSE = {
    "greeting": "按关系阶段区分的打招呼/归营/清晨开场，确立语域，不催主线。",
    "camp_idle": "玩家忙碌时她自己的营地生活与小爱好，证明她不是待命工具。",
    "travel_ambient": "赶路、地形、天气中的低频环境台词，可被任何更高优先级事件打断。",
    "humor": "她专属的幽默方式，笑点落在具体细节上。",
    "awkward_pause": "说岔、猜错、话说一半的尴尬停顿，让人物有呼吸感。",
    "apology": "诚实道歉：点名具体错误并给出具体补救，不自我贬低、不索取原谅。",
    "combat_callout": "战斗/危险打断短喊，取消闲聊，只给可执行的信息。",
    "rescue": "倒地救援与被救后的紧急、清晰、无愧疚台词。",
    "uncertainty": "对未验证物品/未知模组机器/本界不可用配方诚实承认不确定，并给出一个低成本验证法。",
    "verified_fact": "回答技术问题时只陈述本存档已实测或原版通用的事实。",
    "disagreement": "表达不同意见：给判断与理由，把决定权留给玩家。",
    "revise_plan": "在玩家意见或新证据面前改订方案，不赌气、不翻旧账。",
    "player_refusal_grace": "玩家拒绝同行/任务、想去建造、挂机或中途离开时的零愧疚体面出口。",
    "boundary": "她自己的底线、节奏与隐私表达，平静、非惩罚性。",
    "friendship": "不落俗套的友情温度，友情线完整独立。",
    "romance_private": "成年人自愿开启的恋爱线私密台词，严格 pair_private，克制、尊重同意。",
    "silence": "刻意的无言回应：此刻开口是错的，用在场与小动作代替。",
    "grief": "幸存者对已永久离世同伴的哀悼，或玩家拒绝仪式时的零愧疚回应。",
    "lore": "仅限公开设定与有争议传闻的世界观闲谈，传闻明确标为传闻。",
    "pair_banter": "关于另外两位同伴的公开、可共享的打趣或评价。",
    "player_build": "对玩家建筑/农田/机器的具体回应，不说空泛夸奖。",
    "interaction_reply": "回应玩家的主动交互（递物、展示、邀请坐下、挥手）。",
    "memory_callback": "只引用本存档真实发生且有记录的事件的回忆。",
    "slice": "Playable-on-Paper 纵切片锚点台词。",
}
SAVE_OBSERVED_CTX = {"combat_callout", "rescue", "verified_fact", "memory_callback", "player_build",
                     "interaction_reply", "apology", "revise_plan", "slice", "disagreement",
                     "player_refusal_grace", "uncertainty", "grief"}
COOLDOWN_S = {
    "greeting": 1800, "camp_idle": 900, "travel_ambient": 600, "humor": 1200, "awkward_pause": 1800,
    "apology": 3600, "combat_callout": 6, "rescue": 4, "uncertainty": 120, "verified_fact": 120,
    "disagreement": 600, "revise_plan": 600, "player_refusal_grace": 300, "boundary": 3600, "friendship": 3600,
    "romance_private": 7200, "silence": 1200, "grief": 86400, "lore": 3600, "pair_banter": 1800,
    "player_build": 1800, "interaction_reply": 300, "memory_callback": 86400, "slice": 0,
}
ALL_INTERRUPTS = ["combat_danger", "downed_rescue", "player_cancel", "player_walk_away", "mute_toggle",
                  "portal_or_unload", "higher_priority_quest"]
# Contexts that may fire at camp (co-presence = in party OR at_camp) instead of requiring party membership.
CAMP_OK_CTX = {"camp_idle", "silence", "grief", "romance_private", "boundary", "greeting"}
# IMM-001: only unprompted ambient chatter is suppressed while muted; explicit replies use subtitles/bubbles.
MUTE_SUPPRESSED_CTX = {"camp_idle", "travel_ambient", "humor", "pair_banter", "greeting"}
# CRIT-006: the folded-map crease gestures are reserved for Aria's personal Chapter 4.
CH04_ONLY_ANIMS = {"anim.aria.hide_map_crease", "anim.aria.smooth_out_crease"}


def norm_line(s: str) -> str:
    return re.sub(r"[\s，。！？、…；：,.!?;:“”\"'‘’（）()—\-·]+", "", s)


def load_module(path: Path):
    spec = importlib.util.spec_from_file_location(path.stem, path)
    mod = importlib.util.module_from_spec(spec)
    assert spec and spec.loader
    spec.loader.exec_module(mod)
    return mod


def corpus_ids() -> set[str]:
    sys.path.insert(0, str(DESIGN_ROOT / "validation"))
    import graph_and_state as g  # noqa: E402

    ids: set[str] = set()
    for p in sorted(DESIGN_ROOT.rglob("*.json")):
        rel = p.relative_to(DESIGN_ROOT)
        if rel.parts[0] in ("schemas", "validation", "reviews", "dialogue"):
            continue
        try:
            doc = json.loads(p.read_text(encoding="utf-8"))
        except Exception:  # noqa: BLE001 - other owners' in-progress files
            continue
        for r in g.extract_records_from_document(doc, str(rel)):
            ids.add(r.record_id)
    m = json.loads((DESIGN_ROOT / "schemas" / "id_manifest.json").read_text(encoding="utf-8"))
    ids |= {p["id"] for p in m.get("registered_props", [])}
    return ids


class Builder:
    def __init__(self) -> None:
        self.known = corpus_ids()
        self.errors: list[str] = []
        self.unbound: set[str] = set()
        self.bound: set[str] = set()
        self.seen_norm: dict[str, str] = {}

    # -- helpers -----------------------------------------------------------------------------
    def err(self, msg: str) -> None:
        self.errors.append(msg)

    def ref(self, rid):
        if rid is None:
            return None
        if rid in self.known:
            self.bound.add(rid)
            return rid
        self.unbound.add(rid)
        return None

    def dep(self, rid: str, where: str) -> str | None:
        if rid in self.known:
            return rid
        self.err(f"{where}: unknown dependency {rid!r}")
        return None

    def check_text(self, rid: str, text: str | None, where: str = "line") -> None:
        if text is None:
            return
        for b in BANNED:
            if b in text:
                self.err(f"{rid}: banned phrase {b!r} in {where}")
        if "*" in text:
            self.err(f"{rid}: stage-direction asterisk in {where}")
        n = norm_line(text)
        if len(n) < 2:
            self.err(f"{rid}: {where} too short")
            return
        if n in self.seen_norm and self.seen_norm[n].split("#")[0] != rid.split("#")[0]:
            self.err(f"{rid}: duplicate {where} text of {self.seen_norm[n]}")
        self.seen_norm.setdefault(n, rid)

    @staticmethod
    def witness(scope: str, cid: str | None):
        if scope == "private":
            others = [CHAR[c] for c in COMPANIONS if CHAR[c] != cid]
            return {
                "scope": "pair_private",
                "allowed_knowers": ["player", cid],
                "excluded_companions": others,
                "shareable_in_group_banter": False,
                "requires_explicit_disclosure": True,
            }
        return {
            "scope": "party_present",
            "allowed_knowers": ["player", "present_party"],
            "shareable_in_group_banter": True,
            "requires_explicit_disclosure": False,
        }

    @staticmethod
    def forbidden(unlocked: set[str]) -> list[str]:
        return [s for s in AUTHOR_ONLY_SECRETS if s not in unlocked]

    # -- single-speaker bank line ---------------------------------------------------------------
    def build_line(self, c: str, e: dict) -> dict:
        cid = CHAR[c]
        k = e.get("k", "")
        rid = f"dlg.{c}.{k}"
        if not re.fullmatch(r"[a-z0-9_]{2,60}", k):
            self.err(f"{rid}: bad key")
        ctx = e.get("ctx")
        if ctx not in CTX_MIN:
            self.err(f"{rid}: bad ctx {ctx!r}")
            ctx = "camp_idle"
        emo, intent = e.get("emo"), e.get("intent")
        if emo not in EMOTIONS:
            self.err(f"{rid}: bad emo {emo!r}")
        if intent not in INTENTS:
            self.err(f"{rid}: bad intent {intent!r}")
        is_sil = "silence" in e and e.get("silence")
        line = None if is_sil else e.get("line")
        if not is_sil and not line:
            self.err(f"{rid}: missing line")
        if is_sil and e.get("line"):
            self.err(f"{rid}: both line and silence")
        self.check_text(rid, line)
        if is_sil:
            self.check_text(rid, e["silence"], "silence")
        if line and len(line) > 200:
            self.err(f"{rid}: line > 200 chars")

        scope = "private" if (e.get("scope") == "private" or ctx in ("romance_private", "boundary")) else "party"
        after_flag = e.get("after_flag")
        quest = e.get("quest")
        stage = e.get("stage")
        rstate = e.get("romance_state")
        about = e.get("about")
        when = e.get("when") or []

        layer = e.get("layer") or ("save_observed" if (ctx in SAVE_OBSERVED_CTX or after_flag or quest) else "public_canon")
        if ctx == "lore" and not (after_flag or quest):
            layer = e.get("layer") or "public_canon"

        # predicates ----------------------------------------------------------------------------
        preds: list[dict] = [{"op": "alive", "companion": cid, "expected": True}]
        if k == "slice_first_contact":
            # Remote crystal call before recruitment (IMM-004): no co-presence requirement at all.
            pass
        elif ctx not in CAMP_OK_CTX:
            preds.append({"op": "party_contains", "companion": cid, "expected": True})
        else:
            # Camp-capable contexts still require local co-presence (IMM-002): travelling with the player or at camp.
            preds.append({"op": "any", "predicates": [
                {"op": "party_contains", "companion": cid, "expected": True},
                {"op": "companion_state_is", "companion": cid, "state": "at_camp"},
            ]})
        if scope == "private":
            # Privacy wall (IMM-007): other companions out of the party, or an opt-in private walk is active.
            others = [CHAR[o] for o in COMPANIONS if CHAR[o] != cid]
            preds.append({"op": "any", "predicates": [
                {"op": "all", "predicates": [{"op": "party_contains", "companion": o, "expected": False} for o in others]},
                {"op": "flag", "flag_id": "flag.party.private_walk_active", "expected": True},
            ]})
        if ctx == "combat_callout":
            preds.append({"op": "in_combat", "expected": True})
        elif ctx not in ("rescue", "slice"):
            preds.append({"op": "in_combat", "expected": False})
        if stage:
            if stage not in STAGES:
                self.err(f"{rid}: bad stage {stage}")
            preds.append({"op": "rel_stage_is", "companion": cid, "stage": stage})
        if ctx == "romance_private" or rstate:
            if rstate and rstate not in ROMANCE_STATES:
                self.err(f"{rid}: bad romance_state {rstate}")
            if rstate in ("disabled_by_player",):
                preds.append({"op": "romance_enabled", "expected": False})
            elif ctx == "romance_private":
                preds.append({"op": "romance_enabled", "expected": True})
            if rstate:
                preds.append({"op": "romance_state_is", "companion": cid, "state": rstate})
            else:
                self.err(f"{rid}: romance_private without romance_state")
        for w in when:
            if w not in WHEN_PRED:
                self.err(f"{rid}: bad when tag {w}")
            else:
                preds.append(dict(WHEN_PRED[w]))
        if about:
            if about not in CHAR.values() or about == cid:
                self.err(f"{rid}: bad about {about}")
            elif ctx == "grief":
                preds.append({"op": "companion_state_is", "companion": about, "state": "permanently_dead"})
            else:
                preds.append({"op": "alive", "companion": about, "expected": True})
                preds.append({"op": "party_contains", "companion": about, "expected": True})
        elif ctx == "grief":
            preds.append({"op": "any", "predicates": [
                {"op": "companion_state_is", "companion": CHAR[o], "state": "permanently_dead"}
                for o in COMPANIONS if CHAR[o] != cid]})
        delivery = "live_speech"
        if is_sil:
            delivery = "wordless_presence"
        elif ctx in ("combat_callout", "rescue") or k == "slice_rescue_callout":
            delivery = "overhead_bubble"
        elif k == "slice_first_contact":
            delivery = "crystal_call"
        if delivery == "live_speech" and ctx in MUTE_SUPPRESSED_CTX:
            # IMM-001: only unprompted ambient chatter is suppressed by mute; explicit replies fall back to subtitles.
            preds.append({"op": "muted", "expected": False})

        kg_preds: list[dict] = []
        unlocked: set[str] = set()
        not_flag = e.get("not_flag")
        if not_flag:
            kg_preds.append({"op": "flag", "flag_id": not_flag, "expected": False})
        if ctx == "grief" and about:
            dead = about.split(".")[1]
            # IMM-002: grief needs a credible way to know (witnessed or told) and respects the grief opt-out.
            kg_preds.append({"op": "any", "predicates": [
                {"op": "flag", "flag_id": f"flag.mort.{dead}.witnessed_by_{c}", "expected": True},
                {"op": "flag", "flag_id": f"flag.disclosure.mort_{dead}_death.to_{c}", "expected": True},
            ]})
            kg_preds.append({"op": "flag", "flag_id": "flag.mort.grief_callbacks_opted_out", "expected": False})
            if "ritual_declined" in k:
                kg_preds.append({"op": "flag", "flag_id": f"flag.mort.{dead}.ritual_opted_out", "expected": True})
        elif ctx == "grief":
            self.err(f"{rid}: grief line without about")
        if after_flag:
            if not re.fullmatch(r"[a-z0-9_]+(\.[a-z0-9_]+)+", after_flag):
                self.err(f"{rid}: bad after_flag {after_flag}")
            kg_preds.append({"op": "flag", "flag_id": after_flag, "expected": True})
            if after_flag in REVEAL_UNLOCKS:
                unlocked.add(REVEAL_UNLOCKS[after_flag])
        if quest:
            if ctx == "memory_callback":
                kg_preds.append({"op": "quest_state", "quest_id": quest, "state": "completed"})
            else:
                kg_preds.append({"op": "any", "predicates": [
                    {"op": "quest_state", "quest_id": quest, "state": "active"},
                    {"op": "quest_state", "quest_id": quest, "state": "completed"},
                ]})
        deduped_kg: list[dict] = []
        seen_kg: set[str] = set()
        for pred in kg_preds:
            sig = json.dumps(pred, sort_keys=True, ensure_ascii=False)
            if sig not in seen_kg:
                seen_kg.add(sig)
                deduped_kg.append(pred)
        kg_preds = deduped_kg

        # dependencies ---------------------------------------------------------------------------
        deps = [cid]
        if quest:
            deps.append(quest)
        if stage:
            deps.append(f"rel.stage.{stage}")
        if ctx == "romance_private" or rstate:
            deps.append(f"rom.route.{c}")
        if about:
            deps.append(about)
        if ctx == "combat_callout":
            deps.append("surv.rule.combat_interrupt_banter")
        if ctx == "rescue" or k == "slice_rescue_callout":
            deps += ["mort.state.downed", "surv.rule.rescue_protect_player"]
        if ctx == "grief":
            deps.append("mort.state.permanently_dead")
        if scope == "private":
            deps.append("rel.rule.privacy_wall_pair_vs_banter")
        if ctx == "player_refusal_grace":
            deps.append("rel.rule.afk_break_non_punitive")
        if ctx == "apology":
            deps.append("rel.rule.repair_honest_apology_and_action")
        for p in e.get("props", []) or []:
            deps.append(p)
        for d in e.get("deps", []) or []:
            deps.append(d)
        clean_deps: list[str] = []
        for d in deps:
            dd = self.dep(d, rid)
            if dd and dd not in clean_deps:
                clean_deps.append(dd)

        # presentation --------------------------------------------------------------------------
        if k in SLICE_HOOKS:
            a, s = SLICE_HOOKS[k]
            anim = a[c] if isinstance(a, dict) else a
            audio = s[c] if isinstance(s, dict) else s
        else:
            anim = ANIM_DEFAULT[ctx][c]
            audio = AUDIO_DEFAULT[ctx][c]
            if ctx in ("silence", "travel_ambient"):
                for w in when:
                    if w in AMB_FOR_WHEN:
                        audio = AMB_FOR_WHEN[w]
                        break
            if ctx == "silence" and "rain" not in when:
                anim = "anim.shared.sit_campfire_quiet" if len(rid) % 2 == 0 else anim
        anim = e.get("anim", anim)
        audio = e.get("audio", audio)
        if quest and quest.startswith("quest.aria.ch04") and ctx == "apology":
            anim = "anim.aria.smooth_out_crease"
        if anim in CH04_ONLY_ANIMS and not (quest or "").startswith("quest.aria.ch04"):
            self.err(f"{rid}: {anim} is reserved for quest.aria.ch04_*")

        bubble = e.get("bubble")
        if bubble is None and line and len(line) <= 48 and "\n" not in line:
            bubble = line
        if delivery == "overhead_bubble" and not bubble:
            self.err(f"{rid}: overhead_bubble without <=48 bubble")
        if bubble is not None and (len(bubble) > 48 or "\n" in bubble or "\r" in bubble):
            self.err(f"{rid}: bubble too long / multiline")
        if is_sil:
            bubble = None

        # window / cooldown / interruption ------------------------------------------------------
        if ctx in ("disagreement", "revise_plan", "uncertainty"):
            window = {"expects_player_reply": True, "timeout_seconds": 45, "on_timeout": "graceful_pause",
                      "cancelable": True, "skippable": True}
        elif ctx in ("combat_callout", "rescue"):
            window = {"expects_player_reply": False, "timeout_seconds": 0, "on_timeout": "resume_routine",
                      "cancelable": True, "skippable": True}
        elif is_sil:
            window = {"expects_player_reply": False, "timeout_seconds": 0, "on_timeout": "stay_silent",
                      "cancelable": True, "skippable": True}
        elif ctx in ("romance_private", "boundary", "interaction_reply", "slice"):
            window = {"expects_player_reply": True, "timeout_seconds": 30, "on_timeout": "stay_silent",
                      "cancelable": True, "skippable": True}
        else:
            window = {"expects_player_reply": False, "timeout_seconds": 20, "on_timeout": "resume_routine",
                      "cancelable": True, "skippable": True}
        per_save_once = ctx == "memory_callback" or k in ("slice_first_contact", "slice_recruit_accept", "slice_memory_callback")
        max_per = {"combat_callout": 20, "rescue": 10, "uncertainty": 4, "verified_fact": 4, "interaction_reply": 3}.get(ctx, 1)
        cooldown = {"cooldown_key": rid, "cooldown_seconds": COOLDOWN_S[ctx], "max_per_session": max_per,
                    "per_save_once": per_save_once}
        if ctx == "combat_callout":
            interrupt = {"interruptible_by": ["downed_rescue", "player_cancel", "mute_toggle", "portal_or_unload"],
                         "on_interrupt": "abort_cleanly", "late_reply_policy": "discard_if_stale"}
        elif ctx == "rescue" or k == "slice_rescue_callout":
            interrupt = {"interruptible_by": ["player_cancel", "mute_toggle", "portal_or_unload"],
                         "on_interrupt": "abort_cleanly", "late_reply_policy": "discard_if_stale"}
        elif is_sil:
            interrupt = {"interruptible_by": ["combat_danger", "downed_rescue", "player_cancel", "player_walk_away", "portal_or_unload"],
                         "on_interrupt": "abort_cleanly", "late_reply_policy": "discard_if_context_changed"}
        elif scope == "private":
            interrupt = {"interruptible_by": ALL_INTERRUPTS[:6], "on_interrupt": "defer_to_camp",
                         "late_reply_policy": "discard_if_context_changed"}
        elif ctx in ("disagreement", "revise_plan", "uncertainty", "verified_fact"):
            interrupt = {"interruptible_by": ALL_INTERRUPTS, "on_interrupt": "pause_and_offer_resume",
                         "late_reply_policy": "discard_if_context_changed"}
        else:
            interrupt = {"interruptible_by": ALL_INTERRUPTS, "on_interrupt": "switch_to_combat_bark",
                         "late_reply_policy": "discard_if_stale" if ctx != "grief" else "discard_if_muted"}

        # cost & truth ----------------------------------------------------------------------------
        if is_sil or ctx in ("combat_callout", "rescue"):
            cost = "local_zero_cost"
        elif ctx in ("uncertainty", "verified_fact"):
            cost = "tool_assisted_llm"
        elif ctx == "romance_private":
            cost = "private_scene_llm"
        else:
            cost = "offline_authored_only"
        if ctx in ("combat_callout", "rescue"):
            authority, store = "local_game_deterministic", "ephemeral_session"
        elif ctx == "memory_callback":
            authority, store = "sqlite_save_memory", "sqlite_world_db"
        elif ctx in ("uncertainty", "verified_fact"):
            authority, store = "mcinsight_or_snapshot_tool", "ephemeral_session"
        else:
            authority, store = "authored_static_canon", "none_static_asset"
        sot = {"authority": authority, "epistemic_layer": layer, "persistence_store": store,
               "llm_may_mutate_state": False}
        if is_sil:
            fb = {"mode": "silent_graceful_skip", "behavior": "保持无言在场；若动画或音频不可用则仅维持站位/坐姿，不补任何台词。",
                  "fallback_ref_id": None, "fallback_line_zh": None, "offline_safe": True}
        elif ctx in ("uncertainty", "verified_fact"):
            fb = {"mode": "honest_uncertainty_line",
                  "behavior": "工具/快照不可用或超时：直接使用本句作者撰写版本，不补充任何未经验证的机制或配方。",
                  "fallback_ref_id": None, "fallback_line_zh": line, "offline_safe": True}
        elif ctx in ("combat_callout", "rescue"):
            fb = {"mode": "subtitle_and_visual_cue", "behavior": "静音或音频缺失时仅显示头顶短字幕与动作提示，零模型调用。",
                  "fallback_ref_id": None, "fallback_line_zh": bubble or line, "offline_safe": True}
        else:
            fb = {"mode": "offline_authored_line", "behavior": "离线、慢模型或迟到回复时直接播出本句作者撰写版本。",
                  "fallback_ref_id": None, "fallback_line_zh": line, "offline_safe": True}

        kind = "silence_beat" if is_sil else ("ambient_bark" if ctx in ("combat_callout", "travel_ambient", "camp_idle") and line and len(line) <= 48 else "dialogue_line")
        priority = "P0" if ctx in ("slice", "combat_callout", "rescue", "uncertainty", "player_refusal_grace", "silence", "greeting", "disagreement", "revise_plan") else ("P2" if ctx in ("lore",) else "P1")
        purpose = PURPOSE[ctx] + (f" {e['note']}" if e.get("note") else "")

        rec = {
            "id": rid,
            "record_kind": kind,
            "version": "1.0.0",
            "l10n_key": None if is_sil else f"aria.narrative.dlg.{c}.{k}",
            "owner": "@dialogue-designer",
            "priority": priority,
            "dependencies": clean_deps,
            "state_predicates": preds,
            "outcome_or_purpose": purpose[:500],
            "source_of_truth": sot,
            "fallback": fb,
            "cost_class": cost,
            "epistemic_layer": layer,
            "witness_scope": self.witness(scope, cid),
            "speaker": cid,
            "audience": ["player"] if scope == "private" else ["player", "present_party"],
            "delivery_medium": delivery,
            "requires_speaker_alive": True,
            "knowledge_gate": {
                "required_epistemic_layers": [layer],
                "required_predicates": kg_preds,
                "forbidden_secret_ids": self.forbidden(unlocked),
            },
            "emotional_state": emo,
            "is_silence": bool(is_sil),
            "line_zh": line,
            "silence_stage_direction_zh": e["silence"] if is_sil else None,
            "overhead_bubble_zh": bubble,
            "intent": intent,
            "response_window": window,
            "anim_ref": self.ref(anim),
            "audio_ref": self.ref(audio),
            "cooldown": cooldown,
            "interruption_policy": interrupt,
            "quest_ref_id": quest if (quest and quest in self.known) else None,
        }
        if quest and quest not in self.known:
            self.err(f"{rid}: unknown quest {quest}")
        return rec

    # -- multi-turn / batched / silence scenes -----------------------------------------------------
    def build_multi(self, s: dict) -> dict:
        k = s["k"]
        rid = f"dlg.multi.{k}"
        lead = s["lead"]
        participants = s.get("participants", [lead])
        scope = s.get("scope", "party")
        layer = s.get("layer", "save_observed")
        cost = s.get("cost", "offline_authored_only")
        turns_out = []
        for i, t in enumerate(s["turns"], start=1):
            spk = t["s"]
            if t.get("anim") in CH04_ONLY_ANIMS and not (s.get("quest") or "").startswith("quest.aria.ch04"):
                self.err(f"{rid}#t{i}: {t['anim']} is reserved for quest.aria.ch04_*")
            sil = "silence" in t
            text = None if sil else t["line"]
            self.check_text(f"{rid}#t{i}", text, "turn")
            st = {
                "turn_index": i,
                "speaker": spk,
                "is_silence": bool(sil),
                "line_zh": text,
                "emotional_state": t["emo"],
                "intent": t["intent"][:80],
                "anim_ref": self.ref(t.get("anim")),
                "audio_ref": self.ref(t.get("audio")),
            }
            if sil:
                st["silence_note_zh"] = t["silence"][:240]
            if t.get("effects"):
                st["effects"] = t["effects"]
            if t["emo"] not in EMOTIONS:
                self.err(f"{rid}#t{i}: bad emo {t['emo']}")
            turns_out.append(st)
        preds = [{"op": "alive", "companion": p, "expected": True} for p in participants]
        if s.get("remote"):
            pass  # crystal call before recruitment: no co-presence
        elif s.get("camp_ok"):
            preds += [{"op": "any", "predicates": [
                {"op": "party_contains", "companion": p, "expected": True},
                {"op": "companion_state_is", "companion": p, "state": "at_camp"},
            ]} for p in participants]
        else:
            preds += [{"op": "party_contains", "companion": p, "expected": True} for p in participants]
        preds += s.get("preds", [])
        if scope == "private":
            others = [CHAR[o] for o in COMPANIONS if CHAR[o] != lead]
            preds.append({"op": "any", "predicates": [
                {"op": "all", "predicates": [{"op": "party_contains", "companion": o, "expected": False} for o in others]},
                {"op": "flag", "flag_id": "flag.party.private_walk_active", "expected": True},
            ]})
        if s.get("anim") in CH04_ONLY_ANIMS and not (s.get("quest") or "").startswith("quest.aria.ch04"):
            self.err(f"{rid}: {s['anim']} is reserved for quest.aria.ch04_*")
        is_sil = bool(s.get("silence"))
        line = None if is_sil else s["line"]
        self.check_text(rid, line, "scene line")
        bubble = s.get("bubble")
        if bubble is None and line and len(line) <= 48:
            bubble = line
        deps = []
        for d in [*participants, *s.get("deps", [])]:
            dd = self.dep(d, rid)
            if dd and dd not in deps:
                deps.append(dd)
        quest = s.get("quest")
        if quest:
            self.dep(quest, rid)
        unlocked = {REVEAL_UNLOCKS[f] for f in s.get("unlock_flags", []) if f in REVEAL_UNLOCKS}
        delivery = s.get("delivery", "wordless_presence" if is_sil else "live_speech")
        if cost == "batched_group_llm" and scope != "party":
            self.err(f"{rid}: batched banter must be party scope")
        if is_sil:
            fb = {"mode": "silent_graceful_skip", "behavior": s.get("fallback_behavior", "保持在场与沉默；不补台词、不调用模型。"),
                  "fallback_ref_id": None, "fallback_line_zh": None, "offline_safe": True}
        else:
            fb = {"mode": s.get("fallback_mode", "offline_authored_line"),
                  "behavior": s.get("fallback_behavior", "离线或模型迟到：按作者撰写的全部回合逐句播出，选项结果完全由本地状态决定。"),
                  "fallback_ref_id": None, "fallback_line_zh": line, "offline_safe": True}
        rec = {
            "id": rid,
            "record_kind": s.get("kind", "silence_beat" if is_sil else "multi_turn_scene"),
            "version": "1.0.0",
            "l10n_key": None if is_sil else f"aria.narrative.dlg.multi.{k}",
            "owner": "@dialogue-designer",
            "priority": s.get("priority", "P0"),
            "dependencies": deps,
            "state_predicates": preds,
            "outcome_or_purpose": s["purpose"][:500],
            "source_of_truth": {"authority": s.get("authority", "authored_static_canon"), "epistemic_layer": layer,
                                "persistence_store": s.get("store", "none_static_asset"), "llm_may_mutate_state": False},
            "fallback": fb,
            "cost_class": cost,
            "epistemic_layer": layer,
            "witness_scope": self.witness("private" if scope == "private" else "party", lead),
            "speaker": lead,
            "audience": ["player"] if scope == "private" else s.get("audience", ["player", "present_party"]),
            "delivery_medium": delivery,
            "requires_speaker_alive": True,
            "knowledge_gate": {"required_epistemic_layers": [layer], "required_predicates": s.get("kg", []),
                               "forbidden_secret_ids": self.forbidden(unlocked)},
            "emotional_state": s["emo"],
            "is_silence": is_sil,
            "line_zh": line,
            "silence_stage_direction_zh": s.get("silence") if is_sil else None,
            "overhead_bubble_zh": None if is_sil else bubble,
            "intent": s["intent"],
            "response_window": s.get("window", {"expects_player_reply": not is_sil, "timeout_seconds": 0 if is_sil else 60,
                                               "on_timeout": "stay_silent" if is_sil else "graceful_pause",
                                               "cancelable": True, "skippable": True}),
            "anim_ref": self.ref(s.get("anim")),
            "audio_ref": self.ref(s.get("audio")),
            "cooldown": {"cooldown_key": rid, "cooldown_seconds": s.get("cooldown", 3600), "max_per_session": 1,
                         "per_save_once": s.get("once", False)},
            "interruption_policy": s.get("interrupt", {"interruptible_by": ALL_INTERRUPTS, "on_interrupt": "pause_and_offer_resume",
                                                       "late_reply_policy": "discard_if_context_changed"}),
            "multi_turn_turns": turns_out,
            "quest_ref_id": quest if (quest and quest in self.known) else None,
        }
        if cost == "batched_group_llm":
            rec["batched_banter_speakers"] = participants
        if s.get("effects"):
            rec["effects"] = s["effects"]
        return rec


def main() -> int:
    b = Builder()
    summary = {}
    for c in COMPANIONS:
        src = HERE / f"{c}_src.py"
        if not src.exists():
            print(f"[skip] {src.name} not written yet")
            continue
        mod = load_module(src)
        entries = mod.LINES
        keys = [e.get("k") for e in entries]
        dup = {x for x in keys if keys.count(x) > 1}
        if dup:
            b.err(f"{c}: duplicate keys {sorted(dup)}")
        counts: dict[str, int] = {}
        for e in entries:
            counts[e.get("ctx")] = counts.get(e.get("ctx"), 0) + 1
        for ctx, mn in CTX_MIN.items():
            if counts.get(ctx, 0) < mn:
                b.err(f"{c}: ctx {ctx} has {counts.get(ctx, 0)} < {mn}")
        recs = [b.build_line(c, e) for e in entries]
        # Catchphrase / repetition guard: no 5-char run (punctuation stripped) may recur more than 3x per companion.
        grams: dict[str, int] = {}
        for e in entries:
            n = norm_line(e.get("line") or "")
            for g in {n[i:i + 5] for i in range(max(0, len(n) - 4))}:
                grams[g] = grams.get(g, 0) + 1
        over = sorted((g, v) for g, v in grams.items() if v > 3)
        if over:
            b.err(f"{c}: repeated 5-char phrases > 3x: {over[:8]}")
        summary.setdefault(c, {})["max_5gram_repeat"] = max(grams.values()) if grams else 0
        out = {"schema_version": "1.0.0", "collection_id": f"dlg.collection.{c}_bank_v1", "records": recs}
        (DIALOGUE_DIR / f"{c}_lines.json").write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        summary[c] = {"records": len(recs), "silence": sum(1 for r in recs if r["is_silence"]), "by_ctx": counts,
                      "max_5gram_repeat": summary.get(c, {}).get("max_5gram_repeat", 0)}
    msrc = HERE / "multi_src.py"
    if msrc.exists():
        mod = load_module(msrc)
        recs = [b.build_multi(s) for s in mod.SCENES]
        ids = [r["id"] for r in recs]
        if len(ids) != len(set(ids)):
            b.err("multi: duplicate ids")
        out = {"schema_version": "1.0.0", "collection_id": "dlg.collection.multi_turn_v1", "records": recs}
        (DIALOGUE_DIR / "multi_turn_scenes.json").write_text(json.dumps(out, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        summary["multi"] = {"records": len(recs), "silence": sum(1 for r in recs if r["is_silence"]),
                            "batched": sum(1 for r in recs if r["cost_class"] == "batched_group_llm"),
                            "pair_private": sum(1 for r in recs if r["witness_scope"]["scope"] == "pair_private")}
    print(json.dumps(summary, ensure_ascii=False, indent=1))
    print(f"bound presentation refs: {len(b.bound & {x for x in b.bound if x.startswith(('anim.', 'audio.'))})}")
    if b.unbound:
        print(f"[info] {len(b.unbound)} anim/audio refs not on disk yet -> emitted null: {sorted(b.unbound)[:12]}...")
    if b.errors:
        print(f"[FAIL] {len(b.errors)} authoring errors:")
        for m in b.errors:
            print("  -", m)
        return 1
    print("[OK] dialogue bank built")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
