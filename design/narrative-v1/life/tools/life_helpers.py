"""Predicate helpers for companion_life data modules (bounded DSL from common.schema.json)."""

C = {"a": "char.aria", "e": "char.ember", "l": "char.lyra"}

NC = {"op": "in_combat", "expected": False}


def W(cond):
    return {"op": "weather", "condition": cond}


def T(window):
    return {"op": "time_of_day", "window": window}


def F(flag_id, expected=True):
    return {"op": "flag", "flag_id": flag_id, "expected": expected}


def B(tag):
    return {"op": "biome_tag", "tag": tag}


def D(dim):
    return {"op": "dimension_is", "dimension": dim}


def S(c, state):
    return {"op": "companion_state_is", "companion": C[c], "state": state}


def P(c, expected=True):
    return {"op": "party_contains", "companion": C[c], "expected": expected}


def M(mod_id, expected=True):
    return {"op": "mod_present", "mod_id": mod_id, "expected": expected}


def NOT(p):
    return {"op": "not", "predicate": p}


def ANY(*ps):
    return {"op": "any", "predicates": list(ps)}


def ALL(*ps):
    return {"op": "all", "predicates": list(ps)}


def DAYS(n):
    return {"op": "stat_gte", "target": "world", "stat": "days_elapsed", "value": n}


def HP_LTE(n):
    return {"op": "stat_lte", "target": "player", "stat": "health_pct", "value": n}


def PARTY_GTE(n):
    return {"op": "stat_gte", "target": "world", "stat": "party_size", "value": n}


def MUTED(expected=True):
    return {"op": "muted", "expected": expected}


def OFFLINE(expected=True):
    return {"op": "offline_mode", "expected": expected}


def ITEM(tag, n=1):
    return {"op": "has_item_tag", "tag": tag, "min_count": n}


# Deterministic local sensor flags (proposed engine signals, see COMPANION_LIFE_ROUTINES.md section 9)
IDLE_60 = F("flag.life.signal.player_idle_60s")
IDLE_300 = F("flag.life.signal.player_idle_300s")
IDLE_900 = F("flag.life.signal.player_idle_900s")
AT_HOME = F("flag.life.signal.near_home_anchor")
AT_CAMP = F("flag.life.signal.near_camp_anchor")
NEAR_FIRE = F("flag.life.signal.campfire_lit_within_8")
SHELTERED = F("flag.life.signal.roof_overhead")
UNDERGROUND = F("flag.life.signal.below_sky_exposure")
PLAYER_FISHING = F("flag.life.signal.player_fishing_bobber_out")
PLAYER_SLEEPING = F("flag.life.signal.player_in_bed")
NO_QUEST = F("flag.life.signal.no_active_quest_objective")
