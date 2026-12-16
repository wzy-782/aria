"""Corpus-wide graph, state-machine, safety, privacy, fallback, and inventory validators.

Implements static and lightweight deterministic verification for Aria narrative-v1:
  1. Duplicate IDs across the entire corpus + ID namespace compliance
  2. Broken cross-references (with foundation-mode wave-boundary awareness)
  3. Illegal state transitions (mortality, romance/relationship, quest lifecycle)
  4. Unreachable endings and dead-end branches
  5. Cyclic softlocks (Tarjan SCC trap detection + reverse exit reachability)
  6. Missing offline, location-substitute, cast-replacement, and low-cost fallbacks
  7. Non-idempotent reward grants on repeated events
  8. Dead-speaker fresh-line guard & posthumous secret non-leakage
  9. Private-knowledge / confession leakage into shared banter & epistemic provenance
 10. Unsafe code / shell / Minecraft-command / direct-LLM-mutation rejection
 11. Unique inventory counters excluding exact duplicates and cosmetic parameter swaps
"""

from __future__ import annotations

import hashlib
import importlib.util
import json
import re
import sys
import tempfile
from collections import defaultdict, deque
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

CANON_ID_REGEX = re.compile(r"^[a-z0-9_]+(\.[a-z0-9_]+)+$")

CANON_PREFIXES: tuple[str, ...] = (
    "world.era.",
    "world.faction.",
    "world.lore.",
    "world.doc.",
    "world.secret.",
    "char.",
    "prop.",
    "pro.node.",
    "pro.puzzle.",
    "pro.ending.",
    "quest.world.",
    "quest.aria.",
    "quest.ember.",
    "quest.lyra.",
    "rel.axis.",
    "rel.stage.",
    "rel.pair.",
    "rel.rule.",
    "rom.route.",
    "rom.scene.",
    "rom.boundary.",
    "mort.mode.",
    "mort.state.",
    "mort.memorial.",
    "mort.fault.",
    "party.rule.",
    "party.scene.",
    "party.unlock.",
    "surv.profile.",
    "surv.rule.",
    "surv.recovery.",
    "inter.",
    "anim.",
    "life.",
    "dlg.aria.",
    "dlg.ember.",
    "dlg.lyra.",
    "dlg.multi.",
    "dyn.tpl.",
    "dyn.mem.",
    "audio.voice.",
    "audio.sfx.",
    "audio.motif.",
    "audio.amb.",
    "slice.",
)

# Canonical props registered in CANON.md Section 1
DEFAULT_REGISTERED_PROPS: frozenset[str] = frozenset(
    {
        "prop.society_star_clasp",
        "prop.aria_field_map",
        "prop.aria_map_satchel",
        "prop.aria_brass_compass",
        "prop.ember_goggles",
        "prop.ember_tool_pouch",
        "prop.ember_lantern",
        "prop.ember_wrench_kit",
        "prop.lyra_pointed_hat",
        "prop.lyra_self_writing_atlas",
        "prop.lyra_star_crystal",
    }
)

BUILTIN_ENTITY_TOKENS: frozenset[str] = frozenset(
    {
        "player",
        "solo",
        "none",
        "any",
        "all",
        "party",
        "system",
        "narrator",
        "environment",
        "world",
        "unknown",
        "aria",
        "ember",
        "lyra",
        "society",
        "public",
        "public_world",
        "all_companions",
        "present_party",
        "author_only",
        "society_letter",
        "self",
        "$target_companion",
    }
)

COMPANION_IDS: frozenset[str] = frozenset(
    {"char.aria", "char.ember", "char.lyra", "aria", "ember", "lyra"}
)

# Bounded declarative predicate & effect allowlists (exact match to common.schema.json v1.0.0)
DEFAULT_ALLOWED_PREDICATE_OPS: frozenset[str] = frozenset(
    {
        "all",
        "any",
        "not",
        "always",
        "flag",
        "stat_gte",
        "stat_lte",
        "party_contains",
        "alive",
        "companion_state_is",
        "witnessed",
        "knows_secret",
        "discovered_doc",
        "difficulty_is",
        "romance_enabled",
        "rel_stage_is",
        "romance_state_is",
        "boundary_active",
        "has_item_tag",
        "mod_present",
        "time_of_day",
        "weather",
        "biome_tag",
        "dimension_is",
        "quest_state",
        "choice_taken",
        "in_combat",
        "muted",
        "offline_mode",
        "cooldown_ready",
    }
)

DEFAULT_ALLOWED_EFFECT_OPS: frozenset[str] = frozenset(
    {
        "set_flag",
        "clear_flag",
        "delta_rel",
        "set_rel_stage",
        "set_romance_state",
        "grant_reward_once",
        "record_memory",
        "reveal_secret",
        "advance_quest",
        "set_checkpoint",
        "set_companion_state",
        "unlock_companion",
        "emit_event",
        "set_boundary",
        "spawn_memorial",
        "trigger_local_action",
        "set_cooldown",
        "add_prologue_score",
        "transfer_custody",
    }
)

FORBIDDEN_UNSAFE_OPS: frozenset[str] = frozenset(
    {
        "eval",
        "exec",
        "shell",
        "bash",
        "sh",
        "cmd",
        "command",
        "run_command",
        "system",
        "subprocess",
        "minecraft_cmd",
        "mc_command",
        "execute_command",
        "python",
        "script",
        "code",
        "js",
        "javascript",
        "sql",
        "http",
        "http_request",
        "fetch",
        "file_write",
        "write_file",
        "llm_write",
        "llm_mutate",
        "llm_set_state",
        "direct_llm_mutation",
        "llm_grant_reward",
        "llm_kill",
        "llm_decide_survival",
        "raw_code",
        "raw_expression",
        "arbitrary_op",
    }
)

FORBIDDEN_UNSAFE_KEYS: frozenset[str] = frozenset(
    {
        "shell_command",
        "bash_script",
        "python_code",
        "eval_expr",
        "exec_script",
        "raw_script",
        "mc_command",
        "minecraft_command",
        "llm_state_patch",
        "direct_llm_write",
        "allow_llm_state_mutation",
        "delegate_survival_to_llm",
    }
)

UNSAFE_CODE_PATTERNS: tuple[re.Pattern[str], ...] = (
    re.compile(r"\b(__import__|subprocess|os\.system|os\.popen|eval\s*\(|exec\s*\()"),
    re.compile(r"(\$\(|`[^`]+`|;\s*rm\s+-rf\b|\|\s*sh\b|\|\s*bash\b)"),
    re.compile(r"(^|\s)/(give|kill|tp|teleport|op|deop|summon|setblock|fill|execute|gamemode)\s+"),
)

NON_IDEMPOTENT_REWARD_OPS: frozenset[str] = frozenset(
    {
        "grant_reward",
        "give_reward",
        "give_item",
        "add_item",
        "grant_item",
        "award_item",
        "grant_xp",
        "spawn_loot",
        "drop_reward",
    }
)

# Legal companion lifecycle transitions (aligned with common.schema.json CompanionLifecycleState)
LIVING_COMPANION_STATES: frozenset[str] = frozenset(
    {
        "unrecruited",
        "correspondence_only",
        "active_follower",
        "at_camp",
        "injured",
        "downed",
        "recovering_at_camp",
        "departed",
        "unmet",
        "available",
        "active",
        "camp",
        "standby",
        "recovering",
        "alive",
    }
)
DEAD_COMPANION_STATES: frozenset[str] = frozenset({"dead", "deceased", "permanently_dead"})

ILLEGAL_COMPANION_TRANSITIONS: set[tuple[str, str]] = {
    (dead_s, live_s) for dead_s in DEAD_COMPANION_STATES for live_s in LIVING_COMPANION_STATES
}

LEGAL_QUEST_STATES: frozenset[str] = frozenset(
    {
        "locked",
        "available",
        "active",
        "in_progress",
        "postponed",
        "completed",
        "failed_recoverable",
        "failed_permanent",
        "declined",
        "closed_declined",
        "skipped",
        "skipped_recap_available",
        "recap",
    }
)

ILLEGAL_QUEST_TRANSITIONS: set[tuple[str, str]] = {
    ("completed", "locked"),
    ("completed", "available"),
    ("completed", "active"),
    ("completed", "in_progress"),
}

ROMANTIC_STAGES: frozenset[str] = frozenset(
    {
        "romantic_interest",
        "mutual_interest",
        "confessed",
        "dating",
        "committed",
        "committed_romance",
        "committed_partner",
        "partnered",
        "romance_active",
        "reconciled_romance",
    }
)

ARCHIVAL_DELIVERY_MODES: frozenset[str] = frozenset(
    {
        "prewritten_letter",
        "letter",
        "memorial_inscription",
        "memorial",
        "recorded_archive",
        "archive",
        "journal_excerpt",
        "historical_document",
        "society_letter",
    }
)

PRIVATE_WITNESS_SCOPES: frozenset[str] = frozenset(
    {
        "private",
        "pair_private",
        "companion_private",
        "private_pair",
        "single_companion",
        "player_only",
        "confession",
        "confidential",
    }
)

SHARED_WITNESS_SCOPES: frozenset[str] = frozenset(
    {
        "shared",
        "party",
        "party_present",
        "party_shared",
        "group_banter",
        "shared_banter",
        "public",
        "world_public",
        "all_present",
    }
)

ACCEPTANCE_TARGETS: dict[str, int] = {
    "world_eras": 3,
    "world_factions": 3,
    "world_lore_entries": 10,
    "world_documents": 18,
    "world_secrets": 6,
    "characters": 3,
    "prologue_nodes": 8,
    "world_chapters": 6,
    "personal_chapters": 18,  # 6-10 per companion x 3
    "side_quests": 45,  # 15-20 per companion x 3
    "dynamic_templates": 50,
    "memory_callbacks": 50,
    "interactions": 100,
    "life_reactions": 100,
    "dialogue_lines": 450,  # 150+ per companion x 3
    "animations": 60,
    "audio_cues": 20,
}

# Mapping of record-collection keys inside bundle JSON files
BUNDLE_COLLECTION_KEYS: tuple[str, ...] = (
    "records",
    "items",
    "entries",
    "eras",
    "factions",
    "lore_entries",
    "documents",
    "secrets",
    "nodes",
    "puzzles",
    "endings",
    "chapters",
    "quests",
    "side_quests",
    "characters",
    "profiles",
    "dialogues",
    "dialogue_events",
    "events",
    "lines",
    "banters",
    "interactions",
    "reactions",
    "routines",
    "animations",
    "audio_cues",
    "motifs",
    "sfx",
    "voices",
    "templates",
    "callbacks",
    "memories",
    "rules",
    "stages",
    "axes",
    "pairs",
    "routes",
    "scenes",
    "boundaries",
    "modes",
    "states",
    "memorials",
    "faults",
    "transitions",
    "props",
)

# Fields that hold single or list references to other record IDs
REF_FIELD_NAMES: frozenset[str] = frozenset(
    {
        "dependencies",
        "next_ids",
        "next_id",
        "next_node_id",
        "next_node_override_id",
        "skip_to_node_id",
        "prev_ids",
        "entry_node",
        "start_node",
        "ending_ids",
        "reachable_ending_ids",
        "skip_target",
        "anim_ref",
        "anim_refs",
        "audio_ref",
        "audio_refs",
        "prop_ref",
        "prop_refs",
        "keepsake_prop_id",
        "portable_fallback_item",
        "memorial_ref",
        "secret_ref",
        "secret_refs",
        "secret_id",
        "related_secrets",
        "unlocks_secret_ids",
        "quest_ref",
        "quest_ref_id",
        "quest_refs",
        "replacement_quest_hooks",
        "escalates_to_mortality_fault_id",
        "document_refs",
        "doc_id",
        "contradicted_by",
        "contradicts_doc_ids",
        "clue_refs",
        "era_ref",
        "faction_ref",
        "related_ids",
        "unlocks",
        "fallback_ref",
        "fallback_ref_id",
        "referenced_secrets",
        "referenced_memories",
        "reveal_document_ids",
        "required_documents",
        "required_clues",
        "checkpoint_next_id",
        "linked_companion_arcs",
        "boundary_id",
        "audio_sync_cue_id",
        "anim_id",
    }
)


def load_schema_constraints(schema_dir: Path | None) -> dict[str, Any]:
    """Dynamically extract Predicate/EffectOp allowlists, props, and ID prefixes from frozen schemas."""
    result: dict[str, Any] = {
        "allowed_predicate_ops": set(DEFAULT_ALLOWED_PREDICATE_OPS),
        "allowed_effect_ops": set(DEFAULT_ALLOWED_EFFECT_OPS),
        "registered_props": set(DEFAULT_REGISTERED_PROPS),
        "allowed_prefixes": list(CANON_PREFIXES),
    }
    if not schema_dir or not schema_dir.exists():
        return result

    common_path = schema_dir / "common.schema.json"
    if common_path.exists():
        try:
            common_doc = json.loads(common_path.read_text(encoding="utf-8"))
            defs = common_doc.get("$defs", {})
            pred_ops = {
                branch["properties"]["op"]["const"]
                for branch in defs.get("Predicate", {}).get("oneOf", [])
                if isinstance(branch, dict)
                and isinstance(branch.get("properties", {}).get("op", {}).get("const"), str)
            }
            eff_ops = {
                branch["properties"]["op"]["const"]
                for branch in defs.get("EffectOp", {}).get("oneOf", [])
                if isinstance(branch, dict)
                and isinstance(branch.get("properties", {}).get("op", {}).get("const"), str)
            }
            if pred_ops:
                result["allowed_predicate_ops"] = pred_ops
            if eff_ops:
                result["allowed_effect_ops"] = eff_ops
        except Exception:  # noqa: BLE001
            pass

    manifest_path = schema_dir / "id_manifest.json"
    if manifest_path.exists():
        try:
            manifest_doc = json.loads(manifest_path.read_text(encoding="utf-8"))
            # Collect registered prop IDs if listed
            for prop_key in ("registered_props", "props", "prop_ids"):
                val = manifest_doc.get(prop_key)
                if isinstance(val, list):
                    for item in val:
                        if isinstance(item, str) and item.startswith("prop."):
                            result["registered_props"].add(item)
                        elif isinstance(item, dict) and isinstance(item.get("id"), str):
                            result["registered_props"].add(item["id"])
                elif isinstance(val, dict):
                    for k in val:
                        if isinstance(k, str) and k.startswith("prop."):
                            result["registered_props"].add(k)
            # Collect prefixes if listed
            prefixes = manifest_doc.get("prefixes") or manifest_doc.get("id_prefixes")
            if isinstance(prefixes, dict):
                for p in prefixes:
                    norm = p.rstrip("*")
                    if norm and norm not in result["allowed_prefixes"]:
                        result["allowed_prefixes"].append(norm)
            elif isinstance(prefixes, list):
                for entry in prefixes:
                    if isinstance(entry, str):
                        norm = entry.rstrip("*")
                        if norm and norm not in result["allowed_prefixes"]:
                            result["allowed_prefixes"].append(norm)
                    elif isinstance(entry, dict):
                        p = str(entry.get("prefix", "")).rstrip("*")
                        if p and p not in result["allowed_prefixes"]:
                            result["allowed_prefixes"].append(p)
        except Exception:  # noqa: BLE001
            pass

    return result


@dataclass(frozen=True)
class Finding:
    """Single defect or warning found by graph/state/safety validators."""

    check: str
    severity: str  # "error" | "warning" | "info"
    code: str
    message: str
    record_id: str = ""
    file: str = ""
    path: str = "$"

    def to_dict(self) -> dict[str, str]:
        return {
            "check": self.check,
            "severity": self.severity,
            "code": self.code,
            "record_id": self.record_id,
            "file": self.file,
            "path": self.path,
            "message": self.message,
        }


@dataclass
class ExtractedRecord:
    """Normalized handle for a single narrative-v1 JSON record."""

    record_id: str
    data: dict[str, Any]
    source_file: str
    json_path: str
    collection_key: str = ""
    category: str = ""


def classify_record_category(record_id: str, collection_key: str, data: dict[str, Any]) -> str:
    """Infer canonical inventory category from record ID, type, or collection key."""
    rtype = str(data.get("record_type", data.get("type", ""))).lower()
    if record_id.startswith("world.era.") or collection_key == "eras":
        return "world_eras"
    if record_id.startswith("world.faction.") or collection_key == "factions":
        return "world_factions"
    if record_id.startswith("world.lore.") or collection_key == "lore_entries":
        return "world_lore_entries"
    if record_id.startswith("world.doc.") or collection_key == "documents":
        return "world_documents"
    if record_id.startswith("world.secret.") or collection_key == "secrets":
        return "world_secrets"
    if record_id.startswith("char.") or rtype == "character":
        return "characters"
    if record_id.startswith("pro."):
        return "prologue_nodes"
    if record_id.startswith("quest.world."):
        return "world_chapters"
    if record_id.startswith(("quest.aria.", "quest.ember.", "quest.lyra.")):
        if "side" in record_id or data.get("quest_kind") == "side_quest" or collection_key == "side_quests":
            return "side_quests"
        return "personal_chapters"
    if record_id.startswith("dyn.tpl."):
        return "dynamic_templates"
    if record_id.startswith("dyn.mem."):
        return "memory_callbacks"
    if record_id.startswith("inter."):
        return "interactions"
    if record_id.startswith("life."):
        return "life_reactions"
    if record_id.startswith("dlg."):
        return "dialogue_lines"
    if record_id.startswith("anim."):
        return "animations"
    if record_id.startswith("audio."):
        return "audio_cues"
    if record_id.startswith("rel."):
        return "relationship_rules"
    if record_id.startswith("rom."):
        return "romance_scenes"
    if record_id.startswith("mort."):
        return "mortality_rules"
    if record_id.startswith("party."):
        return "party_rules"
    if record_id.startswith("surv."):
        return "survival_rules"
    if record_id.startswith("prop."):
        return "props"
    if record_id.startswith("slice."):
        return "vertical_slice"
    return collection_key or rtype or "other"


def extract_records_from_document(doc: Any, source_file: str) -> list[ExtractedRecord]:
    """Extract all ID-bearing records from a JSON document (single record, list, or bundle)."""
    extracted: list[ExtractedRecord] = []

    def _visit_collection(items: Any, col_key: str, base_path: str) -> None:
        if isinstance(items, list):
            for idx, elem in enumerate(items):
                if isinstance(elem, dict) and isinstance(elem.get("id"), str):
                    rid = elem["id"]
                    extracted.append(
                        ExtractedRecord(
                            record_id=rid,
                            data=elem,
                            source_file=source_file,
                            json_path=f"{base_path}[{idx}]",
                            collection_key=col_key,
                            category=classify_record_category(rid, col_key, elem),
                        )
                    )
        elif isinstance(items, dict):
            for map_k, elem in items.items():
                if isinstance(elem, dict) and isinstance(elem.get("id"), str):
                    rid = elem["id"]
                    extracted.append(
                        ExtractedRecord(
                            record_id=rid,
                            data=elem,
                            source_file=source_file,
                            json_path=f"{base_path}.{map_k}",
                            collection_key=col_key,
                            category=classify_record_category(rid, col_key, elem),
                        )
                    )

    if isinstance(doc, list):
        _visit_collection(doc, "records", "$")
    elif isinstance(doc, dict):
        if isinstance(doc.get("id"), str):
            rid = doc["id"]
            extracted.append(
                ExtractedRecord(
                    record_id=rid,
                    data=doc,
                    source_file=source_file,
                    json_path="$",
                    collection_key="root",
                    category=classify_record_category(rid, "root", doc),
                )
            )
        for key in BUNDLE_COLLECTION_KEYS:
            if key in doc:
                _visit_collection(doc[key], key, f"$.{key}")

    return extracted


def _is_quest_like(rec: ExtractedRecord) -> bool:
    rid = rec.record_id
    rtype = str(rec.data.get("record_kind", rec.data.get("record_type", rec.data.get("type", "")))).lower()
    return (
        rid.startswith(("quest.", "pro.node.", "pro.ending.", "pro.puzzle."))
        or rtype in ("quest_node", "prologue_node", "quest_chapter", "side_quest")
        or ("choices" in rec.data and ("objective" in rec.data or "next_ids" in rec.data))
    )


def _is_dialogue_like(rec: ExtractedRecord) -> bool:
    rid = rec.record_id
    rtype = str(rec.data.get("record_kind", rec.data.get("record_type", rec.data.get("type", "")))).lower()
    return (
        rid.startswith(("dlg.", "inter.", "life."))
        or rtype in ("dialogue_event", "dialogue", "banter", "interaction", "life_reaction")
        or ("speaker" in rec.data and ("line_zh" in rec.data or "silence" in rec.data or "is_silence" in rec.data))
    )


def _is_animation_like(rec: ExtractedRecord) -> bool:
    rid = rec.record_id
    rtype = str(rec.data.get("record_kind", rec.data.get("record_type", rec.data.get("type", "")))).lower()
    return rid.startswith("anim.") or rtype == "animation" or "affected_bones" in rec.data


def _looks_like_record_id(value: str) -> bool:
    return bool(CANON_ID_REGEX.match(value)) and "." in value


def _domain_prefix(record_id: str) -> str:
    parts = record_id.split(".")
    if len(parts) >= 2 and parts[0] in ("world", "pro", "quest", "rel", "rom", "mort", "party", "surv", "dlg", "dyn", "audio"):
        return f"{parts[0]}.{parts[1]}."
    return f"{parts[0]}."


def _iter_predicates_and_effects(
    node: Any,
    path: str,
    kind: str = "",
) -> list[tuple[str, str, Any]]:
    """Collect (kind, json_path, obj) for predicate/effect subtrees inside a record."""
    found: list[tuple[str, str, Any]] = []
    if isinstance(node, dict):
        for k, v in node.items():
            sub_path = f"{path}.{k}"
            if k in (
                "state_predicates",
                "predicates",
                "predicate",
                "conditions",
                "condition",
                "knowledge_gate",
                "reveal_conditions",
                "reveal_predicate",
                "entry_predicate",
                "unlock_predicate",
                "precondition",
            ):
                found.append(("predicate", sub_path, v))
            elif k in (
                "effects",
                "effect",
                "on_enter_effects",
                "on_complete_effects",
                "consequences",
                "outcome_effects",
                "actions",
                "ops",
            ):
                found.append(("effect", sub_path, v))
            else:
                found.extend(_iter_predicates_and_effects(v, sub_path, kind))
    elif isinstance(node, list):
        for idx, item in enumerate(node):
            found.extend(_iter_predicates_and_effects(item, f"{path}[{idx}]", kind))
    return found


# ---------------------------------------------------------------------------
# 1. Duplicate IDs & namespace check
# ---------------------------------------------------------------------------
def check_duplicate_ids(
    records: list[ExtractedRecord],
    allowed_prefixes: tuple[str, ...] = CANON_PREFIXES,
) -> list[Finding]:
    findings: list[Finding] = []
    seen: dict[str, ExtractedRecord] = {}
    for rec in records:
        rid = rec.record_id
        if not CANON_ID_REGEX.match(rid):
            findings.append(
                Finding(
                    check="duplicate_and_id_format",
                    severity="error",
                    code="invalid_id_format",
                    record_id=rid,
                    file=rec.source_file,
                    path=rec.json_path,
                    message=f"Record ID {rid!r} violates stable lowercase ASCII dot-namespace regex",
                )
            )
        elif allowed_prefixes and not any(rid.startswith(p) for p in allowed_prefixes):
            findings.append(
                Finding(
                    check="duplicate_and_id_format",
                    severity="warning",
                    code="unregistered_id_prefix",
                    record_id=rid,
                    file=rec.source_file,
                    path=rec.json_path,
                    message=f"Record ID {rid!r} does not match any registered CANON/id_manifest prefix",
                )
            )

        if rid in seen:
            first = seen[rid]
            findings.append(
                Finding(
                    check="duplicate_and_id_format",
                    severity="error",
                    code="duplicate_id",
                    record_id=rid,
                    file=rec.source_file,
                    path=rec.json_path,
                    message=(
                        f"Duplicate record ID {rid!r}: first defined at "
                        f"{first.source_file}:{first.json_path}, duplicated at {rec.source_file}:{rec.json_path}"
                    ),
                )
            )
        else:
            seen[rid] = rec
    return findings


# ---------------------------------------------------------------------------
# 2. Broken cross-references
# ---------------------------------------------------------------------------
def check_broken_references(
    records: list[ExtractedRecord],
    registered_props: frozenset[str] = DEFAULT_REGISTERED_PROPS,
    extra_known_ids: set[str] | None = None,
    mode: str = "full",
    strict_refs: bool = False,
) -> tuple[list[Finding], list[dict[str, str]]]:
    """Validate cross-references across all records.

    Returns (findings, deferred_cross_wave_refs).
    In foundation mode (not strict_refs), references pointing to unauthored Wave 2-4
    domains are logged as deferred_cross_wave_refs rather than hard errors, while
    intra-wave references (e.g. world.* or any domain present in the corpus) MUST resolve.
    """
    findings: list[Finding] = []
    deferred: list[dict[str, str]] = []

    known_ids: set[str] = {r.record_id for r in records} | set(registered_props)
    if extra_known_ids:
        known_ids |= extra_known_ids

    loaded_top_domains: set[str] = {r.record_id.split(".")[0] for r in records}

    def _collect_refs(obj: Any, path: str, parent_key: str = "") -> list[tuple[str, str]]:
        refs: list[tuple[str, str]] = []
        if isinstance(obj, dict):
            for k, v in obj.items():
                sub_path = f"{path}.{k}"
                if k in ("id", "l10n_key", "$id", "$schema", "schema_version", "version", "owner"):
                    continue
                if k in REF_FIELD_NAMES:
                    refs.extend(_extract_id_strings(v, sub_path))
                elif k in ("speaker", "audience", "knowers", "witnesses", "companion", "companion_id", "target_companion", "from_companion"):
                    refs.extend(_extract_id_strings(v, sub_path, only_dotted=True, allow_placeholder=True))
                elif k in ("cast_replacements", "location_substitutes"):
                    # Keys or values may reference character/node IDs
                    if isinstance(v, dict):
                        for ck, cv in v.items():
                            if _looks_like_record_id(ck):
                                refs.append((ck, f"{sub_path}.{ck}"))
                            refs.extend(_extract_id_strings(cv, f"{sub_path}.{ck}", only_dotted=True))
                    elif isinstance(v, list):
                        for idx, elem in enumerate(v):
                            refs.extend(_collect_refs(elem, f"{sub_path}[{idx}]", k))
                else:
                    refs.extend(_collect_refs(v, sub_path, k))
        elif isinstance(obj, list):
            for idx, elem in enumerate(obj):
                refs.extend(_collect_refs(elem, f"{path}[{idx}]", parent_key))
        return refs

    def _extract_id_strings(
        val: Any,
        path: str,
        only_dotted: bool = False,
        allow_placeholder: bool = False,
    ) -> list[tuple[str, str]]:
        out: list[tuple[str, str]] = []
        if isinstance(val, str):
            low = val.lower()
            if low in BUILTIN_ENTITY_TOKENS or val.startswith("aria.narrative."):
                return out
            if allow_placeholder and val.startswith("$"):
                # Reject any unregistered $placeholder (only $target_companion is in BUILTIN_ENTITY_TOKENS)
                out.append((val, path))
                return out
            if _looks_like_record_id(val):
                out.append((val, path))
            elif not only_dotted and val and not val.startswith(("$", "#")):
                # Could be a bare malformed ref inside a ref field
                if " " not in val and "/" not in val and len(val) < 80:
                    out.append((val, path))
        elif isinstance(val, list):
            for idx, item in enumerate(val):
                out.extend(_extract_id_strings(item, f"{path}[{idx}]", only_dotted=only_dotted, allow_placeholder=allow_placeholder))
        elif isinstance(val, dict):
            # Look for nested id/ref fields inside structured ref objects
            for sub_k in ("id", "ref", "target_id", "next_id", "node_id", "quest_id", "secret_id", "doc_id", "anim_ref", "audio_ref", "replacement_id"):
                if sub_k in val and isinstance(val[sub_k], str):
                    out.extend(_extract_id_strings(val[sub_k], f"{path}.{sub_k}", only_dotted=only_dotted, allow_placeholder=allow_placeholder))
        return out

    for rec in records:
        refs = _collect_refs(rec.data, rec.json_path)
        for target_id, ref_path in refs:
            if target_id in known_ids or target_id.lower() in BUILTIN_ENTITY_TOKENS:
                continue
            target_top = target_id.split(".")[0] if "." in target_id else ""
            if (
                mode == "foundation"
                and not strict_refs
                and target_top
                and target_top not in loaded_top_domains
                and target_top in ("char", "pro", "quest", "rel", "rom", "mort", "party", "surv", "inter", "anim", "life", "dlg", "dyn", "audio", "slice")
            ):
                deferred.append(
                    {
                        "source_record": rec.record_id,
                        "target_ref": target_id,
                        "path": ref_path,
                        "reason": f"Cross-wave forward reference to unauthored '{target_top}.*' domain in Wave 1 foundation mode",
                    }
                )
                continue
            findings.append(
                Finding(
                    check="broken_references",
                    severity="error",
                    code="broken_ref",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=ref_path,
                    message=f"Broken cross-reference {target_id!r} from {rec.record_id} at {ref_path}",
                )
            )

    return findings, deferred


# ---------------------------------------------------------------------------
# 3. Illegal state transitions
# ---------------------------------------------------------------------------
def check_illegal_state_transitions(records: list[ExtractedRecord]) -> list[Finding]:
    findings: list[Finding] = []

    def _inspect_transition_obj(rec: ExtractedRecord, obj: dict[str, Any], path: str) -> None:
        from_state = str(obj.get("from", obj.get("from_state", ""))).lower()
        to_state = str(obj.get("to", obj.get("to_state", ""))).lower()
        domain = str(obj.get("domain", obj.get("state_machine", ""))).lower()
        difficulty = str(obj.get("difficulty", "")).lower()
        romance_enabled = obj.get("romance_enabled")
        mutual = obj.get("requires_mutual_consent", obj.get("mutual_consent", obj.get("mutual", None)))

        # Companion mortality transitions
        if (from_state, to_state) in ILLEGAL_COMPANION_TRANSITIONS:
            findings.append(
                Finding(
                    check="illegal_state_transitions",
                    severity="error",
                    code="illegal_resurrection_transition",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=path,
                    message=f"Illegal companion resurrection transition {from_state!r} -> {to_state!r} (silent resurrection forbidden)",
                )
            )
        if difficulty == "hardcore" and from_state in ("lethal_damage", "downed", "dead") and to_state in ("camp", "recovering", "active"):
            findings.append(
                Finding(
                    check="illegal_state_transitions",
                    severity="error",
                    code="illegal_hardcore_recovery",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=path,
                    message=f"Illegal Hardcore recovery transition {from_state!r} -> {to_state!r}",
                )
            )
        if difficulty == "casual" and to_state in DEAD_COMPANION_STATES:
            findings.append(
                Finding(
                    check="illegal_state_transitions",
                    severity="error",
                    code="illegal_casual_permadeath",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=path,
                    message=f"Illegal Casual permadeath transition {from_state!r} -> {to_state!r}",
                )
            )

        # Quest transitions
        if domain == "quest" or (from_state in LEGAL_QUEST_STATES and to_state in LEGAL_QUEST_STATES):
            if (from_state, to_state) in ILLEGAL_QUEST_TRANSITIONS:
                findings.append(
                    Finding(
                        check="illegal_state_transitions",
                        severity="error",
                        code="illegal_quest_transition",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=path,
                        message=f"Illegal quest state transition {from_state!r} -> {to_state!r} (completed quests cannot revert to locked/available)",
                    )
                )

        # Romance transitions
        if romance_enabled is False and to_state in ROMANTIC_STAGES:
            findings.append(
                Finding(
                    check="illegal_state_transitions",
                    severity="error",
                    code="illegal_romance_when_disabled",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=path,
                    message=f"Illegal transition to romantic stage {to_state!r} while romance_enabled is false",
                )
            )
        if from_state in ("broken_up", "separated", "refused") and to_state in ROMANTIC_STAGES and mutual is False:
            findings.append(
                Finding(
                    check="illegal_state_transitions",
                    severity="error",
                    code="illegal_unilateral_reconciliation",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=path,
                    message=f"Illegal unilateral transition {from_state!r} -> {to_state!r} without mutual consent",
                )
            )

    def _walk(rec: ExtractedRecord, obj: Any, path: str) -> None:
        if isinstance(obj, dict):
            if ("from" in obj or "from_state" in obj) and ("to" in obj or "to_state" in obj):
                _inspect_transition_obj(rec, obj, path)
            # Handle MortStateRecord {state_name, allowed_next_states}
            if isinstance(obj.get("state_name"), str) and isinstance(obj.get("allowed_next_states"), list):
                from_s = obj["state_name"].lower()
                for idx, nxt in enumerate(obj["allowed_next_states"]):
                    if isinstance(nxt, str):
                        _inspect_transition_obj(
                            rec,
                            {"from_state": from_s, "to_state": nxt.lower(), "domain": "mortality"},
                            f"{path}.allowed_next_states[{idx}]",
                        )
            # Check effect ops that illegally resurrect or violate romance disabled
            op = str(obj.get("op", "")).lower()
            if op == "set_companion_state":
                from_s = str(obj.get("from_state", obj.get("previous_state", ""))).lower()
                to_s = str(obj.get("state", obj.get("to_state", obj.get("value", "")))).lower()
                if (from_s, to_s) in ILLEGAL_COMPANION_TRANSITIONS or obj.get("resurrect") is True:
                    findings.append(
                        Finding(
                            check="illegal_state_transitions",
                            severity="error",
                            code="illegal_resurrection_effect",
                            record_id=rec.record_id,
                            file=rec.source_file,
                            path=path,
                            message=f"Effect attempts forbidden companion resurrection ({from_s!r} -> {to_s!r})",
                        )
                    )
            if op == "set_relationship_stage":
                target_stage = str(obj.get("stage", obj.get("value", ""))).lower()
                if target_stage in ROMANTIC_STAGES and obj.get("ignore_romance_toggle") is True:
                    findings.append(
                        Finding(
                            check="illegal_state_transitions",
                            severity="error",
                            code="illegal_romance_override",
                            record_id=rec.record_id,
                            file=rec.source_file,
                            path=path,
                            message=f"Effect forces romantic stage {target_stage!r} ignoring romance_enabled toggle",
                        )
                    )
            for k, v in obj.items():
                _walk(rec, v, f"{path}.{k}")
        elif isinstance(obj, list):
            for idx, item in enumerate(obj):
                _walk(rec, item, f"{path}[{idx}]")

    for rec in records:
        _walk(rec, rec.data, rec.json_path)
    return findings


# ---------------------------------------------------------------------------
# 4 & 5. Graph traversal: Unreachable endings & cyclic softlocks
# ---------------------------------------------------------------------------
def _extract_outgoing_edges(rec: ExtractedRecord) -> list[str]:
    edges: list[str] = []
    data = rec.data
    for key in ("next_ids", "next_nodes"):
        val = data.get(key)
        if isinstance(val, list):
            edges.extend(x for x in val if isinstance(x, str))
        elif isinstance(val, str):
            edges.append(val)
    if isinstance(data.get("next_id"), str):
        edges.append(data["next_id"])
    if isinstance(data.get("skip_target"), str):
        edges.append(data["skip_target"])

    for choice in data.get("choices", []) if isinstance(data.get("choices"), list) else []:
        if isinstance(choice, dict):
            for ck in ("next_node_id", "next_id"):
                if isinstance(choice.get(ck), str):
                    edges.append(choice[ck])
            if isinstance(choice.get("next_ids"), list):
                edges.extend(x for x in choice["next_ids"] if isinstance(x, str))

    for branch_key in ("failure_recovery", "postponement", "rejection", "pre_completion"):
        branch = data.get(branch_key)
        if isinstance(branch, dict):
            for bk in ("next_node_id", "next_id", "skip_to_node_id"):
                if isinstance(branch.get(bk), str):
                    edges.append(branch[bk])
            if isinstance(branch.get("next_ids"), list):
                edges.extend(x for x in branch["next_ids"] if isinstance(x, str))
            if isinstance(branch.get("recovery_paths"), list):
                for rp in branch["recovery_paths"]:
                    if isinstance(rp, dict):
                        for rk in ("next_node_id", "next_id"):
                            if isinstance(rp.get(rk), str):
                                edges.append(rp[rk])

    if isinstance(data.get("cast_replacements"), list):
        for cr in data["cast_replacements"]:
            if isinstance(cr, dict) and isinstance(cr.get("next_node_override_id"), str):
                edges.append(cr["next_node_override_id"])

    # Deduplicate preserving order
    seen: set[str] = set()
    unique_edges: list[str] = []
    for e in edges:
        if e not in seen:
            seen.add(e)
            unique_edges.append(e)
    return unique_edges


def _is_entry_node(rec: ExtractedRecord) -> bool:
    d = rec.data
    if d.get("is_entry") is True or d.get("node_role") == "entry":
        return True
    entry_val = d.get("entry")
    if isinstance(entry_val, dict) and entry_val.get("is_start") is True:
        return True
    return False


def _is_ending_node(rec: ExtractedRecord) -> bool:
    d = rec.data
    if d.get("is_ending") is True or d.get("is_terminal_ending") is True or d.get("node_role") in ("ending", "terminal"):
        return True
    if ".ending." in rec.record_id:
        return True
    return False


def _has_graceful_exit(rec: ExtractedRecord) -> bool:
    d = rec.data
    if _is_ending_node(rec) or d.get("graceful_exit") is True or d.get("allow_exit") is True:
        return True
    for k in ("postponement", "rejection"):
        v = d.get(k)
        if isinstance(v, dict) and (v.get("exits_graph") is True or v.get("supported") is True):
            return True
    return False


def _tarjan_scc(nodes: set[str], adj: dict[str, list[str]]) -> list[list[str]]:
    index_counter = 0
    stack: list[str] = []
    on_stack: set[str] = set()
    indices: dict[str, int] = {}
    lowlink: dict[str, int] = {}
    sccs: list[list[str]] = []

    def strongconnect(v: str) -> None:
        nonlocal index_counter
        indices[v] = index_counter
        lowlink[v] = index_counter
        index_counter += 1
        stack.append(v)
        on_stack.add(v)

        for w in adj.get(v, []):
            if w not in nodes:
                continue
            if w not in indices:
                strongconnect(w)
                lowlink[v] = min(lowlink[v], lowlink[w])
            elif w in on_stack:
                lowlink[v] = min(lowlink[v], indices[w])

        if lowlink[v] == indices[v]:
            comp: list[str] = []
            while True:
                w = stack.pop()
                on_stack.remove(w)
                comp.append(w)
                if w == v:
                    break
            sccs.append(comp)

    for n in sorted(nodes):
        if n not in indices:
            strongconnect(n)
    return sccs


def check_graph_reachability_and_softlocks(records: list[ExtractedRecord]) -> list[Finding]:
    """Check unreachable endings, dead-end branches, and cyclic softlocks on quest/prologue graphs."""
    findings: list[Finding] = []
    graph_records = [r for r in records if _is_quest_like(r)]
    if not graph_records:
        return findings

    by_id: dict[str, ExtractedRecord] = {r.record_id: r for r in graph_records}
    nodes = set(by_id.keys())
    adj: dict[str, list[str]] = {}
    in_degree: dict[str, int] = {nid: 0 for nid in nodes}
    rev_adj: dict[str, list[str]] = defaultdict(list)

    for rec in graph_records:
        raw_edges = _extract_outgoing_edges(rec)
        internal_edges = [e for e in raw_edges if e in nodes]
        adj[rec.record_id] = internal_edges
        for target in internal_edges:
            in_degree[target] += 1
            rev_adj[target].append(rec.record_id)

    entry_nodes = {r.record_id for r in graph_records if _is_entry_node(r)}
    ending_nodes = {r.record_id for r in graph_records if _is_ending_node(r)}
    exit_nodes = {r.record_id for r in graph_records if _has_graceful_exit(r)}

    # If no explicit is_entry markers exist, treat non-ending zero-in-degree nodes as entries
    if not entry_nodes:
        entry_nodes = {nid for nid, deg in in_degree.items() if deg == 0 and nid not in ending_nodes}

    # Forward BFS from entry nodes
    reachable: set[str] = set()
    queue: deque[str] = deque(sorted(entry_nodes))
    while queue:
        cur = queue.popleft()
        if cur in reachable:
            continue
        reachable.add(cur)
        for nxt in adj.get(cur, []):
            if nxt not in reachable:
                queue.append(nxt)

    # 4. Unreachable endings
    for end_id in sorted(ending_nodes):
        if end_id not in reachable:
            rec = by_id[end_id]
            findings.append(
                Finding(
                    check="unreachable_endings",
                    severity="error",
                    code="unreachable_ending",
                    record_id=end_id,
                    file=rec.source_file,
                    path=rec.json_path,
                    message=f"Declared ending node {end_id!r} is unreachable from entry nodes {sorted(entry_nodes)}",
                )
            )

    # 5. Cyclic softlocks via Tarjan SCC
    sccs = _tarjan_scc(nodes, adj)
    trap_nodes: set[str] = set()
    for comp in sccs:
        comp_set = set(comp)
        is_cycle = len(comp) > 1 or (len(comp) == 1 and comp[0] in adj.get(comp[0], []))
        if not is_cycle:
            continue
        # Check if any node in the cycle exits the SCC or is an explicit terminal/graceful exit
        has_escape = any(nid in exit_nodes for nid in comp_set)
        if not has_escape:
            for nid in comp_set:
                for nxt in adj.get(nid, []):
                    if nxt not in comp_set:
                        has_escape = True
                        break
                if has_escape:
                    break
        if not has_escape:
            trap_nodes.update(comp_set)
            rep = by_id[sorted(comp)[0]]
            findings.append(
                Finding(
                    check="cyclic_softlocks",
                    severity="error",
                    code="cyclic_softlock",
                    record_id=rep.record_id,
                    file=rep.source_file,
                    path=rep.json_path,
                    message=f"Inescapable cyclic softlock detected across nodes {sorted(comp)} with no exit edge",
                )
            )

    # Also check reverse reachability to any exit/ending node if endings exist
    if exit_nodes:
        can_reach_exit: set[str] = set()
        rqueue: deque[str] = deque(sorted(exit_nodes))
        while rqueue:
            cur = rqueue.popleft()
            if cur in can_reach_exit:
                continue
            can_reach_exit.add(cur)
            for prev in rev_adj.get(cur, []):
                if prev not in can_reach_exit:
                    rqueue.append(prev)

        for nid in sorted(reachable):
            if nid not in can_reach_exit and nid not in trap_nodes:
                rec = by_id[nid]
                # Check if node points outside the loaded graph (cross-chapter link)
                raw_edges = _extract_outgoing_edges(rec)
                has_external = any(e not in nodes for e in raw_edges)
                if not has_external:
                    findings.append(
                        Finding(
                            check="cyclic_softlocks",
                            severity="error",
                            code="dead_end_softlock",
                            record_id=nid,
                            file=rec.source_file,
                            path=rec.json_path,
                            message=f"Reachable node {nid!r} cannot reach any ending or graceful exit (dead-end softlock)",
                        )
                    )

    return findings


# ---------------------------------------------------------------------------
# 6. Missing offline / location / cast / low-cost fallbacks
# ---------------------------------------------------------------------------
def _non_empty(val: Any) -> bool:
    if val is None or val is False:
        return False
    if isinstance(val, (str, list, dict)):
        return len(val) > 0
    return True


def check_missing_fallbacks(records: list[ExtractedRecord]) -> list[Finding]:
    findings: list[Finding] = []
    for rec in records:
        d = rec.data
        fb = d.get("fallback")

        # Quest / Prologue node specific fallback guarantees
        if _is_quest_like(rec):
            offline = d.get("offline_lines")
            if not _non_empty(offline) and isinstance(fb, dict):
                offline = fb.get("offline_lines") or fb.get("offline_path")
            if not _non_empty(offline):
                findings.append(
                    Finding(
                        check="missing_fallbacks",
                        severity="error",
                        code="missing_offline_fallback",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=rec.json_path,
                        message=f"Quest node {rec.record_id!r} is missing offline_lines / authored offline fallback",
                    )
                )

            loc_sub = d.get("location_substitutes")
            if not _non_empty(loc_sub) and isinstance(fb, dict):
                loc_sub = fb.get("location_substitutes") or fb.get("portable_alternative")
            if not _non_empty(loc_sub):
                findings.append(
                    Finding(
                        check="missing_fallbacks",
                        severity="error",
                        code="missing_location_fallback",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=rec.json_path,
                        message=f"Quest node {rec.record_id!r} is missing location_substitutes / portable fallback",
                    )
                )

            cast_rep = d.get("cast_replacements")
            if not _non_empty(cast_rep) and isinstance(fb, dict):
                cast_rep = fb.get("cast_replacements") or fb.get("solo_fallback")
            if not _non_empty(cast_rep):
                findings.append(
                    Finding(
                        check="missing_fallbacks",
                        severity="error",
                        code="missing_cast_fallback",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=rec.json_path,
                        message=f"Quest node {rec.record_id!r} is missing cast_replacements / unavailable-cast fallback",
                    )
                )

        # Animation low-cost fallback & cancellation cleanup
        if _is_animation_like(rec):
            if not _non_empty(d.get("low_cost_fallback")):
                findings.append(
                    Finding(
                        check="missing_fallbacks",
                        severity="error",
                        code="missing_animation_fallback",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=rec.json_path,
                        message=f"Animation {rec.record_id!r} is missing low_cost_fallback",
                    )
                )
            if not _non_empty(d.get("cancellation_cleanup")):
                findings.append(
                    Finding(
                        check="missing_fallbacks",
                        severity="error",
                        code="missing_cancellation_cleanup",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=rec.json_path,
                        message=f"Animation {rec.record_id!r} is missing cancellation_cleanup",
                    )
                )

        # General record fallback check (per ACCEPTANCE.md: every record needs fallback)
        if not _non_empty(fb) and not _is_quest_like(rec) and not _is_animation_like(rec):
            # Allow dialogue records that explicitly define silence or offline fallback
            has_alt = _non_empty(d.get("offline_fallback")) or d.get("is_silence") is True
            if not has_alt:
                findings.append(
                    Finding(
                        check="missing_fallbacks",
                        severity="error",
                        code="missing_record_fallback",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=rec.json_path,
                        message=f"Record {rec.record_id!r} is missing required fallback specification",
                    )
                )

    return findings


# ---------------------------------------------------------------------------
# 7. Non-idempotent reward grants on repeated events
# ---------------------------------------------------------------------------
def check_non_idempotent_rewards(records: list[ExtractedRecord]) -> list[Finding]:
    findings: list[Finding] = []

    def _walk_rewards(rec: ExtractedRecord, obj: Any, path: str) -> None:
        if isinstance(obj, dict):
            op = str(obj.get("op", "")).lower()
            if op in NON_IDEMPOTENT_REWARD_OPS:
                has_guard = bool(
                    obj.get("idempotent") is True
                    and (obj.get("once_key") or obj.get("idempotency_key") or obj.get("reward_id"))
                )
                if not has_guard:
                    findings.append(
                        Finding(
                            check="idempotent_rewards",
                            severity="error",
                            code="non_idempotent_reward_op",
                            record_id=rec.record_id,
                            file=rec.source_file,
                            path=path,
                            message=(
                                f"Non-idempotent reward op {op!r} at {path}: must use 'grant_reward_once' "
                                "with an explicit once_key/idempotency_key"
                            ),
                        )
                    )
            elif op == "grant_reward_once":
                key = obj.get("once_key") or obj.get("idempotency_key") or obj.get("reward_id") or obj.get("grant_id")
                if not isinstance(key, str) or not key.strip():
                    findings.append(
                        Finding(
                            check="idempotent_rewards",
                            severity="error",
                            code="missing_reward_once_key",
                            record_id=rec.record_id,
                            file=rec.source_file,
                            path=path,
                            message="Effect 'grant_reward_once' is missing a non-empty once_key/idempotency_key",
                        )
                    )

            # Check reward objects inside idempotent_rewards or rewards arrays
            if "rewards" in obj and isinstance(obj["rewards"], list):
                for idx, rew in enumerate(obj["rewards"]):
                    if isinstance(rew, dict):
                        idemp = rew.get("idempotent")
                        key = rew.get("once_key") or rew.get("idempotency_key") or rew.get("grant_id") or rew.get("id")
                        if idemp is False or not key:
                            findings.append(
                                Finding(
                                    check="idempotent_rewards",
                                    severity="error",
                                    code="repeatable_reward_exploit",
                                    record_id=rec.record_id,
                                    file=rec.source_file,
                                    path=f"{path}.rewards[{idx}]",
                                    message="Reward entry lacks idempotency key or explicitly disables idempotency",
                                )
                            )
            if "idempotent_rewards" in obj and isinstance(obj["idempotent_rewards"], list):
                for idx, rew in enumerate(obj["idempotent_rewards"]):
                    if isinstance(rew, dict):
                        key = rew.get("once_key") or rew.get("idempotency_key") or rew.get("reward_id") or rew.get("grant_id")
                        if rew.get("idempotent") is False or rew.get("grant_on_replay") is True or rew.get("grant_on_recap") is True or not key:
                            findings.append(
                                Finding(
                                    check="idempotent_rewards",
                                    severity="error",
                                    code="non_idempotent_quest_reward",
                                    record_id=rec.record_id,
                                    file=rec.source_file,
                                    path=f"{path}.idempotent_rewards[{idx}]",
                                    message="Quest idempotent_rewards entry allows duplicate grants on replay or lacks once_key",
                                )
                            )

            if obj.get("replay_grants_rewards") is True or obj.get("allow_duplicate_rewards") is True:
                findings.append(
                    Finding(
                        check="idempotent_rewards",
                        severity="error",
                        code="replay_reward_exploit",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=path,
                        message="Record explicitly permits duplicate reward grants on replay",
                    )
                )

            for k, v in obj.items():
                _walk_rewards(rec, v, f"{path}.{k}")
        elif isinstance(obj, list):
            for idx, item in enumerate(obj):
                _walk_rewards(rec, item, f"{path}[{idx}]")

    for rec in records:
        _walk_rewards(rec, rec.data, rec.json_path)
    return findings


# ---------------------------------------------------------------------------
# 8. Dead-speaker fresh-line guard
# ---------------------------------------------------------------------------
def _predicate_requires_dead(pred: Any, speaker: str) -> bool:
    """Return True if a predicate AST explicitly selects for the speaker being dead."""
    speaker_short = speaker.split(".")[-1].lower()
    if isinstance(pred, dict):
        op = str(pred.get("op", "")).lower()
        target = str(pred.get("companion", pred.get("target", pred.get("value", "")))).lower()
        target_short = target.split(".")[-1] if target else ""
        if op == "not" and isinstance(pred.get("arg", pred.get("predicate")), dict):
            inner = pred.get("arg", pred.get("predicate"))
            iop = str(inner.get("op", "")).lower()
            itarget = str(inner.get("companion", inner.get("target", ""))).lower().split(".")[-1]
            if iop in ("alive", "companion_alive") and itarget == speaker_short:
                return True
        if op in ("alive", "companion_alive") and target_short == speaker_short and pred.get("expected", pred.get("equals")) is False:
            return True
        if op in ("companion_state", "companion_state_is") and target_short == speaker_short:
            st = str(pred.get("state", pred.get("equals", ""))).lower()
            if st in DEAD_COMPANION_STATES:
                return True
        for v in pred.values():
            if _predicate_requires_dead(v, speaker):
                return True
    elif isinstance(pred, list):
        return any(_predicate_requires_dead(item, speaker) for item in pred)
    return False


def check_dead_speaker_guard(records: list[ExtractedRecord]) -> list[Finding]:
    findings: list[Finding] = []
    for rec in records:
        d = rec.data
        speaker = str(d.get("speaker", "")).lower()
        if speaker not in COMPANION_IDS:
            continue

        delivery = str(d.get("delivery_medium", d.get("delivery_mode", d.get("channel", "live_speech")))).lower()
        is_archival = (
            d.get("is_archival") is True
            or delivery in ARCHIVAL_DELIVERY_MODES
        )
        is_silence = d.get("is_silence") is True or d.get("silence") is True

        if is_archival or is_silence:
            continue

        # Fresh spoken line by a companion MUST NOT allow dead speaker
        if (
            d.get("allow_dead_speaker") is True
            or d.get("require_speaker_alive") is False
            or d.get("requires_speaker_alive") is False
        ):
            findings.append(
                Finding(
                    check="dead_speaker_guard",
                    severity="error",
                    code="dead_speaker_allowed",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=rec.json_path,
                    message=f"Fresh dialogue line {rec.record_id!r} for {speaker!r} permits dead speaker",
                )
            )

        speaker_state = str(d.get("speaker_state", d.get("required_speaker_state", ""))).lower()
        if speaker_state in DEAD_COMPANION_STATES:
            findings.append(
                Finding(
                    check="dead_speaker_guard",
                    severity="error",
                    code="dead_speaker_fresh_line",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=rec.json_path,
                    message=f"Fresh dialogue line {rec.record_id!r} fires while speaker {speaker!r} is {speaker_state!r}",
                )
            )

        for key in ("state_predicates", "predicates", "conditions", "knowledge_gate"):
            if key in d and _predicate_requires_dead(d[key], speaker):
                findings.append(
                    Finding(
                        check="dead_speaker_guard",
                        severity="error",
                        code="dead_speaker_predicate",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=f"{rec.json_path}.{key}",
                        message=f"Fresh dialogue line {rec.record_id!r} predicates dead state for its own speaker {speaker!r}",
                    )
                )

    return findings


# ---------------------------------------------------------------------------
# 9. Private-knowledge / confession leakage & epistemic provenance
# ---------------------------------------------------------------------------
def _extract_witness_scope_info(ws_val: Any) -> tuple[str, bool | None, list[str]]:
    """Unpack either structured WitnessScope object or flat scope string."""
    if isinstance(ws_val, dict):
        scope = str(ws_val.get("scope", "")).lower()
        shareable = ws_val.get("shareable_in_group_banter")
        knowers = [str(x) for x in ws_val.get("allowed_knowers", [])] if isinstance(ws_val.get("allowed_knowers"), list) else []
        return scope, shareable if isinstance(shareable, bool) else None, knowers
    return str(ws_val or "").lower(), None, []


def check_private_knowledge_leakage(records: list[ExtractedRecord]) -> list[Finding]:
    findings: list[Finding] = []

    private_ids: set[str] = set()
    author_only_ids: set[str] = set()
    no_posthumous_leak_ids: set[str] = set()

    for rec in records:
        d = rec.data
        scope, shareable, _ = _extract_witness_scope_info(d.get("witness_scope", d.get("privacy", "")))
        layer = str(d.get("epistemic_layer", "")).lower()
        if (
            scope in PRIVATE_WITNESS_SCOPES
            or shareable is False
            and scope in PRIVATE_WITNESS_SCOPES
            or d.get("is_confession") is True
            or d.get("is_private") is True
        ):
            private_ids.add(rec.record_id)
        if layer == "author_only":
            author_only_ids.add(rec.record_id)
        dcp = str(d.get("dead_companion_policy", "")).lower()
        if any(tok in dcp for tok in ("no_posthumous_leak", "sealed_on_death", "never_leak", "严禁", "不得通过遗物", "不得泄露", "不泄露")):
            no_posthumous_leak_ids.add(rec.record_id)

        # Validate internal consistency of structured WitnessScope object
        if isinstance(d.get("witness_scope"), dict):
            if scope in PRIVATE_WITNESS_SCOPES | {"author_only"} and shareable is True:
                findings.append(
                    Finding(
                        check="private_knowledge_leakage",
                        severity="error",
                        code="private_scope_marked_shareable",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=f"{rec.json_path}.witness_scope",
                        message=f"Record {rec.record_id!r} has private/author_only witness_scope={scope!r} with shareable_in_group_banter=true",
                    )
                )

    for rec in records:
        d = rec.data
        scope, shareable, _ = _extract_witness_scope_info(d.get("witness_scope", ""))
        layer = str(d.get("epistemic_layer", "")).lower()
        audience = d.get("audience", [])
        if isinstance(audience, str):
            audience_list = [audience]
        elif isinstance(audience, list):
            audience_list = [str(x) for x in audience]
        else:
            audience_list = []

        companion_audience = [a for a in audience_list if a.lower() in COMPANION_IDS]
        batched_speakers = d.get("batched_banter_speakers", [])
        is_shared_banter = (
            scope in SHARED_WITNESS_SCOPES
            or shareable is True
            or d.get("is_shared_banter") is True
            or rec.record_id.startswith("dlg.multi.")
            or len(companion_audience) > 1
            or (isinstance(batched_speakers, list) and len(batched_speakers) > 1)
        )

        # Confession / private dialogue cannot target multiple companions simultaneously
        if (scope in PRIVATE_WITNESS_SCOPES or d.get("is_confession") is True) and len(companion_audience) > 1:
            findings.append(
                Finding(
                    check="private_knowledge_leakage",
                    severity="error",
                    code="confession_multi_companion_audience",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=f"{rec.json_path}.audience",
                    message=f"Private/confession record {rec.record_id!r} targets multiple companions {companion_audience}",
                )
            )

        # Check references to private memories / confessions / author_only secrets in shared banter
        referenced_facts: list[str] = []
        for fk in ("referenced_memories", "referenced_secrets", "shared_facts", "facts_exposed", "topic_refs", "secret_refs", "memory_refs"):
            val = d.get(fk)
            if isinstance(val, list):
                referenced_facts.extend(str(x) for x in val)
            elif isinstance(val, str):
                referenced_facts.append(val)

        # Check explicit disclosure predicate
        pred_blob = json.dumps(
            {k: d.get(k) for k in ("state_predicates", "predicates", "conditions", "knowledge_gate") if k in d},
            ensure_ascii=False,
        ).lower()

        if is_shared_banter:
            for fact_id in referenced_facts:
                if fact_id in private_ids and "disclosed_to_party" not in pred_blob and "shared_consent" not in pred_blob:
                    findings.append(
                        Finding(
                            check="private_knowledge_leakage",
                            severity="error",
                            code="private_confession_banter_leak",
                            record_id=rec.record_id,
                            file=rec.source_file,
                            path=rec.json_path,
                            message=(
                                f"Shared banter {rec.record_id!r} exposes private/confession fact {fact_id!r} "
                                "without explicit party disclosure consent"
                            ),
                        )
                    )
            if d.get("includes_private_memories") is True or d.get("leak_private_confession") is True:
                findings.append(
                    Finding(
                        check="private_knowledge_leakage",
                        severity="error",
                        code="shared_banter_includes_private",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=rec.json_path,
                        message=f"Shared banter {rec.record_id!r} explicitly enables private memory inclusion",
                    )
                )

        # Author-only secret leaked into player-facing dialogue/document without knowledge gate
        if _is_dialogue_like(rec) or rec.record_id.startswith("world.doc."):
            for fact_id in referenced_facts:
                if fact_id in author_only_ids:
                    has_gate = bool(d.get("knowledge_gate") or d.get("reveal_conditions") or d.get("state_predicates"))
                    if not has_gate or d.get("bypass_reveal_gate") is True:
                        findings.append(
                            Finding(
                                check="private_knowledge_leakage",
                                severity="error",
                                code="author_only_secret_leak",
                                record_id=rec.record_id,
                                file=rec.source_file,
                                path=rec.json_path,
                                message=f"Record {rec.record_id!r} exposes author_only secret {fact_id!r} without reveal/knowledge gate",
                            )
                        )

        # Posthumous journal/memorial secret leak check
        delivery = str(d.get("delivery_mode", "")).lower()
        if rec.record_id.startswith("mort.memorial.") or delivery in ("memorial_inscription", "journal_excerpt", "prewritten_letter"):
            for fact_id in referenced_facts:
                if fact_id in no_posthumous_leak_ids:
                    findings.append(
                        Finding(
                            check="private_knowledge_leakage",
                            severity="error",
                            code="posthumous_secret_leak",
                            record_id=rec.record_id,
                            file=rec.source_file,
                            path=rec.json_path,
                            message=f"Memorial/journal {rec.record_id!r} leaks protected secret {fact_id!r} after companion death",
                        )
                    )

        # Epistemic provenance check for save_observed records
        if layer == "save_observed":
            has_prov = any(
                k in d and _non_empty(d[k])
                for k in ("provenance", "witnesses", "observation_source", "source_of_truth", "observed_by", "witness_scope")
            )
            if not has_prov or d.get("fabricates_history") is True:
                findings.append(
                    Finding(
                        check="private_knowledge_leakage",
                        severity="error",
                        code="missing_save_observed_provenance",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=rec.json_path,
                        message=f"save_observed record {rec.record_id!r} lacks witness/provenance metadata or fabricates history",
                    )
                )

    return findings


# ---------------------------------------------------------------------------
# 10. Unsafe code / shell / Minecraft command / direct LLM mutation rejection
# ---------------------------------------------------------------------------
def check_unsafe_operations(
    records: list[ExtractedRecord],
    allowed_predicate_ops: frozenset[str] = DEFAULT_ALLOWED_PREDICATE_OPS,
    allowed_effect_ops: frozenset[str] = DEFAULT_ALLOWED_EFFECT_OPS,
) -> list[Finding]:
    findings: list[Finding] = []

    def _scan_any(rec: ExtractedRecord, obj: Any, path: str, in_exec_context: str = "") -> None:
        if isinstance(obj, dict):
            # Check forbidden keys anywhere in record
            for k, v in obj.items():
                k_low = k.lower()
                if k_low in FORBIDDEN_UNSAFE_KEYS:
                    if v is not False and v is not None and v != "":
                        findings.append(
                            Finding(
                                check="unsafe_operations",
                                severity="error",
                                code="forbidden_unsafe_key",
                                record_id=rec.record_id,
                                file=rec.source_file,
                                path=f"{path}.{k}",
                                message=f"Forbidden unsafe key {k!r} in record {rec.record_id!r}",
                            )
                        )
                if k_low == "source_of_truth":
                    if isinstance(v, dict):
                        if str(v.get("authority", "")).lower() in ("llm", "llm_direct", "llm_direct_write", "cloud_authority"):
                            findings.append(
                                Finding(
                                    check="unsafe_operations",
                                    severity="error",
                                    code="direct_llm_authority_mutation",
                                    record_id=rec.record_id,
                                    file=rec.source_file,
                                    path=f"{path}.{k}.authority",
                                    message=f"Invalid source_of_truth.authority={v.get('authority')!r}: game state authority cannot be delegated to LLM",
                                )
                            )
                        if v.get("llm_may_mutate_state") is True:
                            findings.append(
                                Finding(
                                    check="unsafe_operations",
                                    severity="error",
                                    code="direct_llm_state_mutation",
                                    record_id=rec.record_id,
                                    file=rec.source_file,
                                    path=f"{path}.{k}.llm_may_mutate_state",
                                    message="source_of_truth.llm_may_mutate_state=true violates deterministic local authority invariant",
                                )
                            )
                    elif str(v).lower() in ("llm", "llm_direct", "cloud_authority"):
                        findings.append(
                            Finding(
                                check="unsafe_operations",
                                severity="error",
                                code="direct_llm_authority_mutation",
                                record_id=rec.record_id,
                                file=rec.source_file,
                                path=f"{path}.{k}",
                                message=f"Invalid source_of_truth={v!r}: game state authority cannot be delegated to LLM",
                            )
                        )

            # Check op field inside predicate or effect AST nodes
            if "op" in obj and isinstance(obj["op"], str):
                op_name = obj["op"].strip().lower()
                if op_name in FORBIDDEN_UNSAFE_OPS:
                    findings.append(
                        Finding(
                            check="unsafe_operations",
                            severity="error",
                            code="forbidden_unsafe_op",
                            record_id=rec.record_id,
                            file=rec.source_file,
                            path=f"{path}.op",
                            message=f"Unsafe/forbidden operation {op_name!r} rejected at {path}",
                        )
                    )
                elif in_exec_context == "predicate" and op_name not in allowed_predicate_ops:
                    findings.append(
                        Finding(
                            check="unsafe_operations",
                            severity="error",
                            code="unallowlisted_predicate_op",
                            record_id=rec.record_id,
                            file=rec.source_file,
                            path=f"{path}.op",
                            message=f"Predicate op {op_name!r} is outside bounded declarative allowlist",
                        )
                    )
                elif in_exec_context == "effect" and op_name not in allowed_effect_ops:
                    findings.append(
                        Finding(
                            check="unsafe_operations",
                            severity="error",
                            code="unallowlisted_effect_op",
                            record_id=rec.record_id,
                            file=rec.source_file,
                            path=f"{path}.op",
                            message=f"Effect op {op_name!r} is outside bounded deterministic allowlist",
                        )
                    )

            for k, v in obj.items():
                next_ctx = in_exec_context
                if k in (
                    "state_predicates",
                    "predicates",
                    "predicate",
                    "conditions",
                    "condition",
                    "knowledge_gate",
                    "reveal_conditions",
                    "reveal_predicate",
                    "entry_predicates",
                    "resume_predicates",
                    "failure_conditions",
                    "detection_predicates",
                    "trigger_predicates",
                    "exit_hysteresis_predicates",
                ):
                    next_ctx = "predicate"
                elif k in (
                    "effects",
                    "effect",
                    "idempotent_effects",
                    "on_enter_effects",
                    "on_complete_effects",
                    "consequences",
                    "reveal_consequences",
                    "outcome_effects",
                ):
                    next_ctx = "effect"
                _scan_any(rec, v, f"{path}.{k}", next_ctx)

        elif isinstance(obj, list):
            for idx, item in enumerate(obj):
                _scan_any(rec, item, f"{path}[{idx}]", in_exec_context)

        elif isinstance(obj, str) and in_exec_context:
            for pat in UNSAFE_CODE_PATTERNS:
                if pat.search(obj):
                    findings.append(
                        Finding(
                            check="unsafe_operations",
                            severity="error",
                            code="unsafe_code_or_command_string",
                            record_id=rec.record_id,
                            file=rec.source_file,
                            path=path,
                            message=f"Unsafe code/shell/Minecraft-command pattern detected in {in_exec_context}: {obj!r}",
                        )
                    )
                    break

    for rec in records:
        _scan_any(rec, rec.data, rec.json_path, "")
    return findings


# ---------------------------------------------------------------------------
# 11. Unique inventory counters (excluding duplicates / cosmetic parameter swaps)
# ---------------------------------------------------------------------------
COSMETIC_STRIP_KEYS: frozenset[str] = frozenset(
    {
        "id",
        "l10n_key",
        "title",
        "title_zh",
        "name",
        "name_zh",
        "variant",
        "variant_id",
        "cosmetic_variant",
        "color",
        "tint",
        "biome_label",
        "item_label",
        "slot_value",
        "parameter_value",
        "cooldown_ms",
        "cooldown_sec",
        "weight",
        "priority",
        "version",
        "notes",
        "tags",
    }
)

_NORM_TEMPLATE_RE = re.compile(r"\{[a-zA-Z0-9_.-]+\}|\d+(\.\d+)?")
_NORM_WHITESPACE_RE = re.compile(r"\s+")


def _normalize_for_fingerprint(val: Any) -> Any:
    if isinstance(val, dict):
        return {
            k: _normalize_for_fingerprint(v)
            for k, v in sorted(val.items())
            if k not in COSMETIC_STRIP_KEYS
        }
    if isinstance(val, list):
        return [_normalize_for_fingerprint(item) for item in val]
    if isinstance(val, str):
        norm = _NORM_TEMPLATE_RE.sub("<PARAM>", val.strip())
        norm = _NORM_WHITESPACE_RE.sub(" ", norm)
        return norm
    if isinstance(val, (int, float)) and not isinstance(val, bool):
        return "<NUM>"
    return val


def compute_unique_inventory(records: list[ExtractedRecord]) -> dict[str, Any]:
    """Count unique records per category, excluding exact duplicates and cosmetic parameter swaps."""
    by_category: dict[str, list[ExtractedRecord]] = defaultdict(list)
    for rec in records:
        by_category[rec.category].append(rec)

    categories_report: dict[str, dict[str, Any]] = {}
    excluded_details: list[dict[str, str]] = []
    total_raw = 0
    total_unique = 0
    total_excluded = 0

    for cat in sorted(set(by_category.keys()) | set(ACCEPTANCE_TARGETS.keys())):
        recs = by_category.get(cat, [])
        seen_ids: set[str] = set()
        seen_fps: dict[str, str] = {}
        unique_count = 0
        excluded_count = 0

        for rec in recs:
            # Explicit cosmetic/variant marker is never counted as unique design
            if (
                rec.data.get("is_cosmetic_variant") is True
                or rec.data.get("is_translation_only") is True
                or rec.data.get("is_parameter_swap") is True
            ):
                excluded_count += 1
                excluded_details.append(
                    {
                        "category": cat,
                        "record_id": rec.record_id,
                        "reason": "explicit_cosmetic_or_variant_flag",
                    }
                )
                continue

            if rec.record_id in seen_ids:
                excluded_count += 1
                excluded_details.append(
                    {
                        "category": cat,
                        "record_id": rec.record_id,
                        "reason": "duplicate_id",
                    }
                )
                continue
            seen_ids.add(rec.record_id)

            canonical = _normalize_for_fingerprint(rec.data)
            fp = hashlib.sha256(
                json.dumps(canonical, sort_keys=True, ensure_ascii=False).encode("utf-8")
            ).hexdigest()[:16]

            if fp in seen_fps:
                excluded_count += 1
                excluded_details.append(
                    {
                        "category": cat,
                        "record_id": rec.record_id,
                        "duplicate_of": seen_fps[fp],
                        "reason": "cosmetic_parameter_swap_fingerprint_collision",
                    }
                )
                continue

            seen_fps[fp] = rec.record_id
            unique_count += 1

        target = ACCEPTANCE_TARGETS.get(cat)
        gap = max(0, target - unique_count) if target is not None else 0
        categories_report[cat] = {
            "raw_count": len(recs),
            "unique_count": unique_count,
            "excluded_duplicates": excluded_count,
            "acceptance_target": target,
            "remaining_gap": gap,
        }
        total_raw += len(recs)
        total_unique += unique_count
        total_excluded += excluded_count

    return {
        "total_raw_records": total_raw,
        "total_unique_records": total_unique,
        "total_excluded_duplicates": total_excluded,
        "by_category": categories_report,
        "excluded_details": excluded_details,
    }


# ---------------------------------------------------------------------------
# Wave 5 Deep Cross-Domain Production Audits
# ---------------------------------------------------------------------------
BANNED_CLICHE_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"作为(?:一个|一名)?\s*(?:AI|人工智能|语言模型|助手)", re.IGNORECASE), "ai_self_reference"),
    (
        re.compile(r"(?:有什么我可以帮|还有什么需要我帮|请问还有什么我可以|乐意为您效劳|很高兴为您服务|随时为您服务)"),
        "customer_service_cliche",
    ),
    (re.compile(r"(?:我是你的(?:智能)?助手|好的，我明白了|当然可以！|没问题，请问)"), "assistant_cliche"),
    (re.compile(r"\[(?:系统|提示|旁白|动作|音效)\s*[:：]"), "leaked_stage_direction"),
)

LIVE_DELIVERY_MEDIA: frozenset[str] = frozenset(
    {"live_speech", "overhead_bubble", "crystal_call", "wordless_presence"}
)

MAX_DIALOGUE_EM_DASH_RATIO = 0.10
MIN_LINES_FOR_EM_DASH_THRESHOLD = 5

PROLOGUE_SPOILER_MATH_RE = re.compile(r"360\s*/\s*(?:12|13)(?!\d)")

PLAYER_FACING_JARGON_FIELDS: frozenset[str] = frozenset(
    {
        "player_warning_zh",
        "fallback_line_zh",
        "line_zh",
        "overhead_bubble_zh",
        "offline_lines",
        "prompt_text_zh",
        "silence_preferred_when_zh",
        "acknowledgment_line_zh",
        "label_zh",
    }
)
FOURTH_WALL_JARGON_RE = re.compile(r"(本存档|本档|重读存档)")

DEPRECATED_GRIEF_OPT_OUT_FLAG = "flag.dyn.pref.grief_callbacks_opted_out"
CANONICAL_GRIEF_OPT_OUT_FLAG = "flag.mort.grief_callbacks_opted_out"

REQUIRED_ADAPTER_J1_SYMBOLS: tuple[str, ...] = (
    "NativeTurnRequest",
    "NativeTurnRuntimePort",
    "NativeModelProvider",
    "HeldItemSnapshot",
    "NativeRuntimeMode",
)
REQUIRED_ADAPTER_V12_SYMBOLS: tuple[str, ...] = ("UsageStats",)

PROMPT_AUTHOR_ONLY_SECRET_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"world\.secret\.[a-z0-9_*]*"), "world_secret_id"),
    (re.compile(r"第十三观测员"), "lyra_thirteenth_observer_secret"),
    (re.compile(r"灰炉镇主炉深井暗管"), "ember_hometown_conduit_secret"),
    (re.compile(r"柯林故意"), "aria_father_redaction_secret"),
)

PROMPT_BUDGET_MAX_CHARS = 8000
PROMPT_ALL_FOUR_SKILLS: tuple[str, ...] = ("exploration", "equipment", "survival", "progression")


def check_per_companion_dialogue_quality(
    records: list[ExtractedRecord],
    mode: str = "full",
) -> tuple[list[Finding], dict[str, Any]]:
    """Audit per-companion dialogue unique counts (>=150 each in full mode), silence beats,
    banned assistant clichés, overhead bubble length/single-line, and dead-speaker live guards."""
    findings: list[Finding] = []
    dlg_records = [
        r
        for r in records
        if r.record_id.startswith("dlg.")
        or str(r.data.get("record_kind", r.data.get("record_type", ""))).lower() == "dialogue_event"
    ]
    if not dlg_records:
        return findings, {"present": False, "by_companion": {}}

    per_comp_recs: dict[str, list[ExtractedRecord]] = {
        "char.aria": [],
        "char.ember": [],
        "char.lyra": [],
    }
    silence_counts: dict[str, int] = {"char.aria": 0, "char.ember": 0, "char.lyra": 0}
    cliche_hits = 0
    bubble_violations = 0

    for rec in dlg_records:
        d = rec.data
        speaker = str(d.get("speaker", ""))
        # Separate companion primary lines from multi-turn scenes for strict >=150/char count
        is_multi = rec.record_id.startswith("dlg.multi.") or "multi_turn" in rec.source_file
        if speaker in per_comp_recs and not is_multi:
            per_comp_recs[speaker].append(rec)
        if speaker in silence_counts and d.get("is_silence") is True:
            silence_counts[speaker] += 1

        # Overhead bubble <= 48 chars single-line
        bubble = d.get("overhead_bubble_zh")
        if isinstance(bubble, str):
            if len(bubble) > 48 or "\n" in bubble or "\r" in bubble:
                bubble_violations += 1
                findings.append(
                    Finding(
                        check="dialogue_quality",
                        severity="error",
                        code="overhead_bubble_violation",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=f"{rec.json_path}.overhead_bubble_zh",
                        message=(
                            f"overhead_bubble_zh violates <=48-char single-line limit "
                            f"(len={len(bubble)}, multiline={'\\n' in bubble or '\\r' in bubble})"
                        ),
                    )
                )

        # Banned assistant cliché scan across line_zh, overhead_bubble_zh, and multi_turn_turns
        text_fields: list[tuple[str, str]] = []
        if isinstance(d.get("line_zh"), str):
            text_fields.append(("line_zh", d["line_zh"]))
        if isinstance(bubble, str):
            text_fields.append(("overhead_bubble_zh", bubble))
        for turn in d.get("multi_turn_turns", []) or []:
            if isinstance(turn, dict) and isinstance(turn.get("line_zh"), str):
                text_fields.append((f"multi_turn_turns[{turn.get('turn_index', '?')}].line_zh", turn["line_zh"]))

        for field_path, txt in text_fields:
            for pat, tag in BANNED_CLICHE_PATTERNS:
                if pat.search(txt):
                    cliche_hits += 1
                    findings.append(
                        Finding(
                            check="dialogue_quality",
                            severity="error",
                            code="banned_assistant_cliche",
                            record_id=rec.record_id,
                            file=rec.source_file,
                            path=f"{rec.json_path}.{field_path}",
                            message=f"Banned assistant/stage-leak cliché ({tag}) detected in {rec.record_id!r}: {txt[:60]!r}",
                        )
                    )
                    break

        # Strict live-speech requires_speaker_alive check
        delivery = str(d.get("delivery_medium", d.get("delivery_mode", "live_speech"))).lower()
        if speaker in per_comp_recs and delivery in LIVE_DELIVERY_MEDIA and d.get("is_silence") is not True:
            if d.get("requires_speaker_alive") is False:
                findings.append(
                    Finding(
                        check="dialogue_quality",
                        severity="error",
                        code="dead_speaker_allowed",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=f"{rec.json_path}.requires_speaker_alive",
                        message=f"Live companion dialogue {rec.record_id!r} ({delivery}) has requires_speaker_alive=false",
                    )
                )

    summary_by_comp: dict[str, dict[str, Any]] = {}
    has_full_bank = any(len(v) >= 50 for v in per_comp_recs.values())
    em_dash_violations = 0
    for comp, crecs in per_comp_recs.items():
        c_inv = compute_unique_inventory(crecs)
        uniq = c_inv["total_unique_records"]
        sil = silence_counts[comp]
        non_empty_lines = [
            r for r in crecs if isinstance(r.data.get("line_zh"), str) and r.data["line_zh"].strip()
        ]
        em_dash_lines = sum(1 for r in non_empty_lines if "——" in r.data["line_zh"])
        em_dash_ratio = round(em_dash_lines / len(non_empty_lines), 4) if non_empty_lines else 0.0
        meets_em_dash = (em_dash_lines * 10 <= len(non_empty_lines)) if non_empty_lines else True
        summary_by_comp[comp] = {
            "raw_lines": len(crecs),
            "unique_lines": uniq,
            "excluded_duplicates": c_inv["total_excluded_duplicates"],
            "silence_beats": sil,
            "non_empty_line_count": len(non_empty_lines),
            "em_dash_lines": em_dash_lines,
            "em_dash_ratio": em_dash_ratio,
            "meets_em_dash_threshold": meets_em_dash,
            "meets_150_target": uniq >= 150,
            "meets_silence_target": sil >= 1,
        }
        if mode == "full" and len(non_empty_lines) >= MIN_LINES_FOR_EM_DASH_THRESHOLD and not meets_em_dash:
            em_dash_violations += 1
            findings.append(
                Finding(
                    check="dialogue_quality",
                    severity="error",
                    code="dialogue_em_dash_overuse",
                    record_id=comp,
                    file="dialogue/",
                    path="$",
                    message=(
                        f"Companion {comp} dialogue bank uses em-dash '——' in "
                        f"{em_dash_lines}/{len(non_empty_lines)} ({em_dash_ratio * 100:.1f}%) line_zh entries, "
                        f"exceeding <=10% cadence threshold"
                    ),
                )
            )
        if mode == "full" and has_full_bank:
            if uniq < 150:
                findings.append(
                    Finding(
                        check="dialogue_quality",
                        severity="error",
                        code="dialogue_below_150_per_companion",
                        record_id=comp,
                        file="dialogue/",
                        path="$",
                        message=f"Companion {comp} has only {uniq} unique lines (minimum 150 required)",
                    )
                )
            if sil < 1:
                findings.append(
                    Finding(
                        check="dialogue_quality",
                        severity="error",
                        code="missing_companion_silence_beat",
                        record_id=comp,
                        file="dialogue/",
                        path="$",
                        message=f"Companion {comp} has 0 explicit silence beats (minimum 1 required)",
                    )
                )

    return findings, {
        "present": True,
        "total_dialogue_records": len(dlg_records),
        "by_companion": summary_by_comp,
        "cliche_hits": cliche_hits,
        "bubble_violations": bubble_violations,
        "em_dash_violations": em_dash_violations,
    }


def check_anim_audio_bidirectional_sync(
    records: list[ExtractedRecord],
) -> tuple[list[Finding], dict[str, Any]]:
    """Bidirectional animations <-> audio_cues hit-point sync verifier."""
    findings: list[Finding] = []
    anims = {r.record_id: r for r in records if _is_animation_like(r)}
    audios = {
        r.record_id: r
        for r in records
        if r.record_id.startswith("audio.")
        or str(r.data.get("record_kind", r.data.get("record_type", ""))).lower() == "audio_cue"
    }
    if not anims and not audios:
        return findings, {"present": False, "anim_count": 0, "audio_count": 0}

    anim_to_audio_checked = 0
    audio_to_anim_checked = 0

    # Forward: animation timing_beats[].audio_sync_cue_id -> audio.*
    for aid, arec in anims.items():
        beats = arec.data.get("timing_beats", [])
        if isinstance(beats, list):
            for idx, beat in enumerate(beats):
                if not isinstance(beat, dict):
                    continue
                cue_id = beat.get("audio_sync_cue_id")
                if isinstance(cue_id, str) and cue_id:
                    anim_to_audio_checked += 1
                    if cue_id not in audios:
                        findings.append(
                            Finding(
                                check="anim_audio_sync",
                                severity="error",
                                code="broken_anim_to_audio_sync",
                                record_id=aid,
                                file=arec.source_file,
                                path=f"{arec.json_path}.timing_beats[{idx}].audio_sync_cue_id",
                                message=f"Animation {aid!r} beat {idx} references nonexistent audio cue {cue_id!r}",
                            )
                        )

    # Reverse: audio animation_hit_points[].{anim_id, beat_index} -> anim.* timing_beats
    for cid, crec in audios.items():
        hps = crec.data.get("animation_hit_points", [])
        if isinstance(hps, list):
            for idx, hp in enumerate(hps):
                if not isinstance(hp, dict):
                    continue
                aid = hp.get("anim_id")
                bidx = hp.get("beat_index")
                audio_to_anim_checked += 1
                if not isinstance(aid, str) or aid not in anims:
                    findings.append(
                        Finding(
                            check="anim_audio_sync",
                            severity="error",
                            code="broken_audio_to_anim_sync",
                            record_id=cid,
                            file=crec.source_file,
                            path=f"{crec.json_path}.animation_hit_points[{idx}].anim_id",
                            message=f"Audio cue {cid!r} hit-point {idx} references nonexistent animation {aid!r}",
                        )
                    )
                    continue
                beats = anims[aid].data.get("timing_beats", [])
                beat_map = {
                    b["beat_index"]: b
                    for b in beats
                    if isinstance(b, dict) and isinstance(b.get("beat_index"), int)
                }
                if not isinstance(bidx, int) or bidx not in beat_map:
                    findings.append(
                        Finding(
                            check="anim_audio_sync",
                            severity="error",
                            code="audio_hit_point_beat_oob",
                            record_id=cid,
                            file=crec.source_file,
                            path=f"{crec.json_path}.animation_hit_points[{idx}].beat_index",
                            message=(
                                f"Audio cue {cid!r} hit-point {idx} references invalid beat_index={bidx!r} "
                                f"on {aid!r} (valid beat indices: {sorted(beat_map.keys())})"
                            ),
                        )
                    )
                else:
                    anim_cue = beat_map[bidx].get("audio_sync_cue_id")
                    if isinstance(anim_cue, str) and anim_cue and anim_cue != cid:
                        findings.append(
                            Finding(
                                check="anim_audio_sync",
                                severity="error",
                                code="asymmetric_anim_audio_sync",
                                record_id=cid,
                                file=crec.source_file,
                                path=f"{crec.json_path}.animation_hit_points[{idx}]",
                                message=(
                                    f"Audio cue {cid!r} claims hit-point on {aid!r} beat {bidx}, "
                                    f"but animation beat points to different cue {anim_cue!r}"
                                ),
                            )
                        )

    return findings, {
        "present": True,
        "anim_count": len(anims),
        "audio_count": len(audios),
        "anim_to_audio_links_checked": anim_to_audio_checked,
        "audio_to_anim_links_checked": audio_to_anim_checked,
        "error_count": len(findings),
    }


def check_interaction_life_separation(
    records: list[ExtractedRecord],
) -> tuple[list[Finding], dict[str, Any]]:
    """Verify interactions/ vs life/ strict separation (0 ID overlap, zero build/storage mutation on life.*)."""
    findings: list[Finding] = []
    inter_recs = [
        r
        for r in records
        if r.record_id.startswith("inter.")
        or str(r.data.get("record_kind", "")).lower() == "deliberate_interaction"
    ]
    life_recs = [
        r
        for r in records
        if r.record_id.startswith("life.")
        or str(r.data.get("record_kind", "")).lower() == "environmental_routine"
    ]
    if not inter_recs and not life_recs:
        return findings, {"present": False, "interaction_count": 0, "life_count": 0}

    inter_ids = {r.record_id for r in inter_recs}
    life_ids = {r.record_id for r in life_recs}
    overlap = sorted(inter_ids & life_ids)
    for oid in overlap:
        findings.append(
            Finding(
                check="interaction_life_separation",
                severity="error",
                code="inter_life_id_overlap",
                record_id=oid,
                file="",
                path="$",
                message=f"Record ID {oid!r} overlaps between deliberate interactions and companion life routines",
            )
        )

    for rec in inter_recs:
        if not rec.record_id.startswith("inter."):
            findings.append(
                Finding(
                    check="interaction_life_separation",
                    severity="error",
                    code="inter_life_prefix_mismatch",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=rec.json_path,
                    message=f"deliberate_interaction record {rec.record_id!r} does not use 'inter.*' prefix",
                )
            )

    for rec in life_recs:
        if not rec.record_id.startswith("life."):
            findings.append(
                Finding(
                    check="interaction_life_separation",
                    severity="error",
                    code="inter_life_prefix_mismatch",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=rec.json_path,
                    message=f"environmental_routine record {rec.record_id!r} does not use 'life.*' prefix",
                )
            )
        wp = rec.data.get("world_protection") if isinstance(rec.data.get("world_protection"), dict) else rec.data
        mod_builds = wp.get("modifies_player_builds")
        mod_storage = wp.get("modifies_player_storage")
        if mod_builds is not False:
            findings.append(
                Finding(
                    check="interaction_life_separation",
                    severity="error",
                    code="life_mutates_player_builds",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=f"{rec.json_path}.world_protection.modifies_player_builds",
                    message=f"Companion life routine {rec.record_id!r} must set modifies_player_builds=false (got {mod_builds!r})",
                )
            )
        if mod_storage is not False:
            findings.append(
                Finding(
                    check="interaction_life_separation",
                    severity="error",
                    code="life_mutates_player_storage",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=f"{rec.json_path}.world_protection.modifies_player_storage",
                    message=f"Companion life routine {rec.record_id!r} must set modifies_player_storage=false (got {mod_storage!r})",
                )
            )

    return findings, {
        "present": True,
        "interaction_count": len(inter_recs),
        "life_count": len(life_recs),
        "id_overlap_count": len(overlap),
        "error_count": len(findings),
    }


def check_dynamic_zero_mod_and_epistemic(
    records: list[ExtractedRecord],
) -> tuple[list[Finding], dict[str, Any]]:
    """Audit dynamic/ templates & memory callbacks for zero mod_present:true hard gates,
    strict save_observed provenance, and may_invent_unrecorded_details == false."""
    findings: list[Finding] = []
    dyn_tpls = [
        r
        for r in records
        if r.record_id.startswith("dyn.tpl.")
        or str(r.data.get("record_kind", "")).lower() == "dynamic_quest_template"
    ]
    dyn_mems = [
        r
        for r in records
        if r.record_id.startswith("dyn.mem.")
        or str(r.data.get("record_kind", "")).lower() == "memory_callback"
    ]
    if not dyn_tpls and not dyn_mems:
        return findings, {"present": False, "template_count": 0, "memory_count": 0}

    def _scan_mod_gate(rec: ExtractedRecord, obj: Any, path: str) -> None:
        if isinstance(obj, dict):
            if obj.get("op") == "mod_present" and obj.get("expected") is True:
                findings.append(
                    Finding(
                        check="dynamic_zero_mod_epistemic",
                        severity="error",
                        code="dynamic_hard_mod_gate",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=path,
                        message=f"Dynamic record {rec.record_id!r} has hard third-party mod gate mod_present(expected=true)",
                    )
                )
            for k, v in obj.items():
                _scan_mod_gate(rec, v, f"{path}.{k}")
        elif isinstance(obj, list):
            for idx, elem in enumerate(obj):
                _scan_mod_gate(rec, elem, f"{path}[{idx}]")

    for rec in dyn_tpls:
        _scan_mod_gate(rec, rec.data, rec.json_path)
        if rec.data.get("requires_third_party_mod") is not False:
            findings.append(
                Finding(
                    check="dynamic_zero_mod_epistemic",
                    severity="error",
                    code="dynamic_requires_third_party_mod",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=f"{rec.json_path}.requires_third_party_mod",
                    message=f"Dynamic template {rec.record_id!r} must set requires_third_party_mod=false",
                )
            )

    for rec in dyn_mems:
        _scan_mod_gate(rec, rec.data, rec.json_path)
        fp = rec.data.get("factual_provenance")
        interp = rec.data.get("interpretation")
        if not isinstance(fp, dict) or fp.get("epistemic_layer") != "save_observed":
            findings.append(
                Finding(
                    check="dynamic_zero_mod_epistemic",
                    severity="error",
                    code="dynamic_non_save_observed_provenance",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=f"{rec.json_path}.factual_provenance.epistemic_layer",
                    message=f"Memory callback {rec.record_id!r} factual_provenance must be strictly save_observed",
                )
            )
        if isinstance(fp, dict) and fp.get("requires_disclosure_if_absent") is not True:
            findings.append(
                Finding(
                    check="dynamic_zero_mod_epistemic",
                    severity="error",
                    code="dynamic_missing_absent_disclosure_guard",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=f"{rec.json_path}.factual_provenance.requires_disclosure_if_absent",
                    message=f"Memory callback {rec.record_id!r} must require credible disclosure if companion was absent",
                )
            )
        if not isinstance(interp, dict) or interp.get("may_invent_unrecorded_details") is not False:
            findings.append(
                Finding(
                    check="dynamic_zero_mod_epistemic",
                    severity="error",
                    code="dynamic_invents_unrecorded_details",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=f"{rec.json_path}.interpretation.may_invent_unrecorded_details",
                    message=f"Memory callback {rec.record_id!r} must set interpretation.may_invent_unrecorded_details=false",
                )
            )

    return findings, {
        "present": True,
        "template_count": len(dyn_tpls),
        "memory_count": len(dyn_mems),
        "error_count": len(findings),
    }


_SLICE_DOMAIN_PATTERN = (
    r"(?:world|char|prop|pro|quest|rel|rom|mort|party|surv|inter|anim|life|dlg|dyn|audio|slice)"
)
_SLICE_BRACE_ID_RE = re.compile(
    rf"`?({_SLICE_DOMAIN_PATTERN}(?:\.(?:[a-z0-9_]+|\{{[a-z0-9_,]+\}}))+(?:\.\*|\*)?)`?"
)
_SLICE_ANIM_BEAT_RE = re.compile(r"`(anim\.[a-z0-9_.]+)`\s*\(([^)]+)\)")


def check_playable_slice_integrity(
    slice_path: Path,
    known_ids: set[str],
    records: list[ExtractedRecord],
) -> tuple[list[Finding], dict[str, Any]]:
    """Verify every registered ID (incl. brace-expanded {a,b,c} IDs) and anim beat timestamp
    cited in slice/PLAYABLE_SLICE.md exists and matches the production JSON corpus."""
    findings: list[Finding] = []
    if not slice_path.exists():
        return findings, {"present": False, "cited_ids_count": 0, "beat_citations_checked": 0}

    txt = slice_path.read_text(encoding="utf-8")
    # Include logical quest_id groupings from QuestNode records (e.g. quest.prologue)
    extended_known = set(known_ids)
    for rec in records:
        qid = rec.data.get("quest_id")
        if isinstance(qid, str) and qid:
            extended_known.add(qid)

    expanded_cited: set[str] = set()
    wildcard_cited: set[str] = set()
    for tok in _SLICE_BRACE_ID_RE.findall(txt):
        if tok.endswith("*"):
            wildcard_cited.add(tok[:-1])
        elif "{" in tok:
            m = re.search(r"\{([a-z0-9_,]+)\}", tok)
            if m:
                prefix = tok[: m.start()]
                suffix = tok[m.end() :]
                for part in m.group(1).split(","):
                    expanded_cited.add(prefix + part + suffix)
        else:
            expanded_cited.add(tok)

    missing_ids = sorted(cid for cid in expanded_cited if cid not in extended_known)
    for mid in missing_ids:
        findings.append(
            Finding(
                check="playable_slice_integrity",
                severity="error",
                code="slice_missing_id",
                record_id=mid,
                file=str(slice_path),
                path="$",
                message=f"ID {mid!r} cited in {slice_path.name} does not exist in production JSON corpus",
            )
        )
    for wprefix in sorted(wildcard_cited):
        if not any(kid.startswith(wprefix) for kid in extended_known):
            missing_ids.append(f"{wprefix}*")
            findings.append(
                Finding(
                    check="playable_slice_integrity",
                    severity="error",
                    code="slice_missing_id",
                    record_id=f"{wprefix}*",
                    file=str(slice_path),
                    path="$",
                    message=f"Wildcard prefix '{wprefix}*' cited in {slice_path.name} matches 0 IDs in production JSON corpus",
                )
            )

    anims_by_id = {r.record_id: r.data for r in records if _is_animation_like(r)}
    beat_citations_checked = 0
    for aid, note in _SLICE_ANIM_BEAT_RE.findall(txt):
        if aid not in anims_by_id:
            continue
        beats = {
            b["beat_index"]: b.get("timestamp_ms")
            for b in anims_by_id[aid].get("timing_beats", [])
            if isinstance(b, dict) and isinstance(b.get("beat_index"), int)
        }
        for bidx_s, ms_s in re.findall(r"b(\d+)@(\d+)ms", note):
            beat_citations_checked += 1
            bidx, ms = int(bidx_s), int(ms_s)
            actual = beats.get(bidx)
            if actual != ms:
                findings.append(
                    Finding(
                        check="playable_slice_integrity",
                        severity="error",
                        code="slice_beat_timestamp_mismatch",
                        record_id=aid,
                        file=str(slice_path),
                        path="$",
                        message=(
                            f"Slice cites {aid} b{bidx}@{ms}ms, but animations.json has "
                            f"timestamp_ms={actual!r}"
                        ),
                    )
                )

    return findings, {
        "present": True,
        "slice_file": str(slice_path),
        "cited_ids_count": len(expanded_cited),
        "missing_ids_count": len(missing_ids),
        "beat_citations_checked": beat_citations_checked,
        "error_count": len(findings),
    }


def check_prologue_spoiler_leaks(
    records: list[ExtractedRecord],
) -> tuple[list[Finding], dict[str, Any]]:
    """Enforce zero 360/13 or 360/12 math spoiler leaks in prologue records."""
    findings: list[Finding] = []
    pro_recs = [
        r
        for r in records
        if r.record_id.startswith("pro.") or "prologue" in r.source_file.lower()
    ]
    if not pro_recs:
        return findings, {"present": False, "prologue_records_checked": 0, "error_count": 0}

    def _scan(rec: ExtractedRecord, obj: Any, path: str) -> None:
        if isinstance(obj, dict):
            for k, v in obj.items():
                _scan(rec, v, f"{path}.{k}")
        elif isinstance(obj, list):
            for idx, item in enumerate(obj):
                _scan(rec, item, f"{path}[{idx}]")
        elif isinstance(obj, str):
            m = PROLOGUE_SPOILER_MATH_RE.search(obj)
            if m:
                findings.append(
                    Finding(
                        check="prologue_spoiler_leaks",
                        severity="error",
                        code="prologue_math_spoiler_leak",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=path,
                        message=(
                            f"Prologue record {rec.record_id!r} leaks premature math ratio {m.group(0)!r} "
                            "before World Ch.1"
                        ),
                    )
                )

    for rec in pro_recs:
        _scan(rec, rec.data, rec.json_path)

    return findings, {
        "present": True,
        "prologue_records_checked": len(pro_recs),
        "error_count": len(findings),
    }


def check_player_facing_fourth_wall_jargon(
    records: list[ExtractedRecord],
) -> tuple[list[Finding], dict[str, Any]]:
    """Enforce zero fourth-wall jargon (本存档 / 本档 / 重读存档) in player-facing JSON fields."""
    findings: list[Finding] = []
    fields_checked = 0

    def _scan_text(rec: ExtractedRecord, text: str, path: str, field_name: str) -> None:
        m = FOURTH_WALL_JARGON_RE.search(text)
        if m:
            findings.append(
                Finding(
                    check="fourth_wall_jargon",
                    severity="error",
                    code="player_facing_fourth_wall_jargon",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=path,
                    message=(
                        f"Player-facing field {field_name!r} in {rec.record_id!r} contains fourth-wall "
                        f"jargon {m.group(1)!r}"
                    ),
                )
            )

    def _walk(rec: ExtractedRecord, obj: Any, path: str, in_offline_lines: bool = False) -> None:
        nonlocal fields_checked
        if isinstance(obj, dict):
            for k, v in obj.items():
                sub_path = f"{path}.{k}"
                if k in PLAYER_FACING_JARGON_FIELDS:
                    if k == "offline_lines":
                        _walk(rec, v, sub_path, in_offline_lines=True)
                    elif isinstance(v, str):
                        fields_checked += 1
                        _scan_text(rec, v, sub_path, k)
                    elif isinstance(v, list):
                        for idx, item in enumerate(v):
                            item_path = f"{sub_path}[{idx}]"
                            if isinstance(item, str):
                                fields_checked += 1
                                _scan_text(rec, item, item_path, k)
                            else:
                                _walk(rec, item, item_path, in_offline_lines=False)
                    else:
                        _walk(rec, v, sub_path, in_offline_lines=False)
                elif in_offline_lines and k in ("text", "text_zh") and isinstance(v, str):
                    fields_checked += 1
                    _scan_text(rec, v, sub_path, k)
                else:
                    _walk(rec, v, sub_path, in_offline_lines=in_offline_lines)
        elif isinstance(obj, list):
            for idx, item in enumerate(obj):
                item_path = f"{path}[{idx}]"
                if in_offline_lines and isinstance(item, str):
                    fields_checked += 1
                    _scan_text(rec, item, item_path, "offline_lines")
                else:
                    _walk(rec, item, item_path, in_offline_lines=in_offline_lines)

    for rec in records:
        _walk(rec, rec.data, rec.json_path)

    return findings, {
        "present": fields_checked > 0,
        "fields_checked": fields_checked,
        "error_count": len(findings),
    }


def _has_flag_predicate(node: Any, flag_id: str, expected: bool | None = None) -> bool:
    """Return True if a predicate AST contains op='flag' targeting flag_id (with optional expected value)."""
    if isinstance(node, dict):
        if node.get("op") == "flag" and node.get("flag_id") == flag_id:
            if expected is None or node.get("expected") is expected:
                return True
        return any(_has_flag_predicate(v, flag_id, expected) for v in node.values())
    if isinstance(node, list):
        return any(_has_flag_predicate(item, flag_id, expected) for item in node)
    return False


def check_canonical_grief_opt_out(
    records: list[ExtractedRecord],
) -> tuple[list[Finding], dict[str, Any]]:
    """Enforce zero deprecated flag.dyn.pref.grief_callbacks_opted_out and verify canonical
    flag.mort.grief_callbacks_opted_out across mortality, dialogue (incl. dlg.multi.silence_after_companion_loss),
    and dynamic modules."""
    findings: list[Finding] = []
    deprecated_hits = 0

    def _scan_deprecated(rec: ExtractedRecord, obj: Any, path: str) -> None:
        nonlocal deprecated_hits
        if isinstance(obj, dict):
            for k, v in obj.items():
                _scan_deprecated(rec, v, f"{path}.{k}")
        elif isinstance(obj, list):
            for idx, item in enumerate(obj):
                _scan_deprecated(rec, item, f"{path}[{idx}]")
        elif isinstance(obj, str) and DEPRECATED_GRIEF_OPT_OUT_FLAG in obj:
            deprecated_hits += 1
            findings.append(
                Finding(
                    check="canonical_grief_opt_out",
                    severity="error",
                    code="deprecated_grief_opt_out_flag",
                    record_id=rec.record_id,
                    file=rec.source_file,
                    path=path,
                    message=(
                        f"Deprecated grief opt-out flag {DEPRECATED_GRIEF_OPT_OUT_FLAG!r} found in "
                        f"{rec.record_id!r}; use canonical {CANONICAL_GRIEF_OPT_OUT_FLAG!r}"
                    ),
                )
            )

    for rec in records:
        _scan_deprecated(rec, rec.data, rec.json_path)

    # Check dlg.multi.silence_after_companion_loss explicitly whenever present
    multi_silence_checked = False
    multi_silence_ok = False
    for rec in records:
        if rec.record_id == "dlg.multi.silence_after_companion_loss":
            multi_silence_checked = True
            has_gate = _has_flag_predicate(
                {k: rec.data.get(k) for k in ("knowledge_gate", "state_predicates") if k in rec.data},
                CANONICAL_GRIEF_OPT_OUT_FLAG,
                expected=False,
            )
            multi_silence_ok = has_gate
            if not has_gate:
                findings.append(
                    Finding(
                        check="canonical_grief_opt_out",
                        severity="error",
                        code="missing_canonical_grief_opt_out_gate",
                        record_id=rec.record_id,
                        file=rec.source_file,
                        path=f"{rec.json_path}.knowledge_gate",
                        message=(
                            f"{rec.record_id!r} must gate on canonical "
                            f"{CANONICAL_GRIEF_OPT_OUT_FLAG!r} == false"
                        ),
                    )
                )

    mort_memorials = [r for r in records if r.record_id.startswith("mort.memorial.")]
    dlg_recs = [r for r in records if r.record_id.startswith("dlg.")]
    dyn_recs = [r for r in records if r.record_id.startswith("dyn.")]

    cross_module_present = bool(mort_memorials and dlg_recs and dyn_recs)
    mort_canonical_refs = 0
    dlg_canonical_refs = 0
    dyn_canonical_refs = 0

    if cross_module_present:
        for rec in mort_memorials:
            if CANONICAL_GRIEF_OPT_OUT_FLAG in json.dumps(rec.data, ensure_ascii=False):
                mort_canonical_refs += 1
        if mort_canonical_refs == 0 or mort_canonical_refs < len(mort_memorials):
            missing = [
                r.record_id
                for r in mort_memorials
                if CANONICAL_GRIEF_OPT_OUT_FLAG not in json.dumps(r.data, ensure_ascii=False)
            ]
            findings.append(
                Finding(
                    check="canonical_grief_opt_out",
                    severity="error",
                    code="missing_cross_module_grief_opt_out",
                    record_id=missing[0] if missing else "mort.memorial.*",
                    file="mortality/",
                    path="$",
                    message=(
                        f"Mortality memorial record(s) missing canonical {CANONICAL_GRIEF_OPT_OUT_FLAG!r}: "
                        f"{missing}"
                    ),
                )
            )

        dlg_canonical_refs = sum(
            1
            for r in dlg_recs
            if _has_flag_predicate(
                {k: r.data.get(k) for k in ("knowledge_gate", "state_predicates") if k in r.data},
                CANONICAL_GRIEF_OPT_OUT_FLAG,
                expected=False,
            )
        )
        if dlg_canonical_refs == 0 or not multi_silence_checked:
            findings.append(
                Finding(
                    check="canonical_grief_opt_out",
                    severity="error",
                    code="missing_cross_module_grief_opt_out",
                    record_id="dlg.multi.silence_after_companion_loss",
                    file="dialogue/",
                    path="$",
                    message=(
                        f"Dialogue module missing canonical {CANONICAL_GRIEF_OPT_OUT_FLAG!r} parity "
                        f"(refs={dlg_canonical_refs}, multi_silence_present={multi_silence_checked})"
                    ),
                )
            )

        dyn_canonical_refs = sum(
            1
            for r in dyn_recs
            if _has_flag_predicate(
                {
                    k: r.data.get(k)
                    for k in ("state_predicates", "eligibility_predicates", "factual_provenance", "retrieval_rules")
                    if k in r.data
                },
                CANONICAL_GRIEF_OPT_OUT_FLAG,
            )
        )
        if dyn_canonical_refs == 0:
            findings.append(
                Finding(
                    check="canonical_grief_opt_out",
                    severity="error",
                    code="missing_cross_module_grief_opt_out",
                    record_id="dyn.mem.*",
                    file="dynamic/",
                    path="$",
                    message=(
                        f"Dynamic module missing canonical {CANONICAL_GRIEF_OPT_OUT_FLAG!r} predicate coverage"
                    ),
                )
            )

    return findings, {
        "present": True,
        "deprecated_hits": deprecated_hits,
        "multi_silence_checked": multi_silence_checked,
        "multi_silence_gated": multi_silence_ok,
        "cross_module_present": cross_module_present,
        "mortality_canonical_refs": mort_canonical_refs,
        "dialogue_canonical_refs": dlg_canonical_refs,
        "dynamic_canonical_refs": dyn_canonical_refs,
        "error_count": len(findings),
    }


def check_adapter_mapping_coverage(
    adapter_path: Path,
) -> tuple[list[Finding], dict[str, Any]]:
    """Verify schemas/adapter_mapping.json covers v1.3.0-java-j1 pure-Java contracts and v1.2.0 UsageStats."""
    findings: list[Finding] = []
    if not adapter_path.exists():
        findings.append(
            Finding(
                check="adapter_mapping_coverage",
                severity="error",
                code="adapter_mapping_missing",
                record_id="schemas.runtime_adapter_mapping.v1",
                file=str(adapter_path),
                path="$",
                message=f"Adapter mapping file not found: {adapter_path}",
            )
        )
        return findings, {"present": False, "error_count": 1}

    try:
        doc = json.loads(adapter_path.read_text(encoding="utf-8"))
    except Exception as exc:  # noqa: BLE001
        findings.append(
            Finding(
                check="adapter_mapping_coverage",
                severity="error",
                code="adapter_mapping_invalid_json",
                record_id="schemas.runtime_adapter_mapping.v1",
                file=str(adapter_path),
                path="$",
                message=f"Failed to parse adapter_mapping.json: {exc}",
            )
        )
        return findings, {"present": False, "error_count": 1}

    target_ver = str(doc.get("target_runtime_contract_version", ""))
    compat = [str(v) for v in doc.get("backward_compatible_runtime_contracts", []) if isinstance(v, str)]
    has_j1_version = target_ver == "1.3.0-java-j1" and "1.3.0-java-j1" in compat
    has_v12_version = any(v.startswith("1.2.0") for v in compat)

    if not has_j1_version:
        findings.append(
            Finding(
                check="adapter_mapping_coverage",
                severity="error",
                code="adapter_mapping_missing_j1_version",
                record_id="schemas.runtime_adapter_mapping.v1",
                file=str(adapter_path),
                path="$.target_runtime_contract_version",
                message=(
                    f"adapter_mapping.json must declare target_runtime_contract_version='1.3.0-java-j1' "
                    f"and list it in backward_compatible_runtime_contracts (got target={target_ver!r}, compat={compat!r})"
                ),
            )
        )
    if not has_v12_version:
        findings.append(
            Finding(
                check="adapter_mapping_coverage",
                severity="error",
                code="adapter_mapping_missing_v12_version",
                record_id="schemas.runtime_adapter_mapping.v1",
                file=str(adapter_path),
                path="$.backward_compatible_runtime_contracts",
                message=f"adapter_mapping.json must retain v1.2.0 backward compatibility (got {compat!r})",
            )
        )

    contract_blob = json.dumps(
        {
            "authority_separation": doc.get("authority_separation", {}),
            "field_mappings": doc.get("field_mappings", []),
        },
        ensure_ascii=False,
    )
    missing_j1_symbols = [sym for sym in REQUIRED_ADAPTER_J1_SYMBOLS if sym not in contract_blob]
    missing_v12_symbols = [sym for sym in REQUIRED_ADAPTER_V12_SYMBOLS if sym not in contract_blob]

    if missing_j1_symbols:
        findings.append(
            Finding(
                check="adapter_mapping_coverage",
                severity="error",
                code="adapter_mapping_missing_j1_symbols",
                record_id="schemas.runtime_adapter_mapping.v1",
                file=str(adapter_path),
                path="$.field_mappings",
                message=f"adapter_mapping.json missing v1.3.0-java-j1 contract symbols: {missing_j1_symbols}",
            )
        )
    if missing_v12_symbols:
        findings.append(
            Finding(
                check="adapter_mapping_coverage",
                severity="error",
                code="adapter_mapping_missing_v12_symbols",
                record_id="schemas.runtime_adapter_mapping.v1",
                file=str(adapter_path),
                path="$.field_mappings",
                message=f"adapter_mapping.json missing v1.2.0 symbols: {missing_v12_symbols}",
            )
        )

    return findings, {
        "present": True,
        "target_version": target_ver,
        "j1_symbols_covered": len(REQUIRED_ADAPTER_J1_SYMBOLS) - len(missing_j1_symbols),
        "j1_symbols_required": len(REQUIRED_ADAPTER_J1_SYMBOLS),
        "v12_symbols_covered": len(REQUIRED_ADAPTER_V12_SYMBOLS) - len(missing_v12_symbols),
        "v12_symbols_required": len(REQUIRED_ADAPTER_V12_SYMBOLS),
        "error_count": len(findings),
    }


def discover_companion_prompt_files(characters_dir: Path) -> tuple[list[Path], list[Path]]:
    """Return (existing_prompt_paths, missing_expected_prompt_paths) across aria/ember/lyra."""
    existing: list[Path] = []
    missing: list[Path] = []
    for who in ("aria", "ember", "lyra"):
        for fname in ("SOUL.md", "LORE.md", "BEHAVIOR.md"):
            p = characters_dir / who / "prompts" / fname
            if p.exists():
                existing.append(p)
            else:
                missing.append(p)
    return existing, missing


def check_prompt_author_only_secrets(
    prompt_paths: list[Path],
    *,
    missing_expected_paths: list[Path] | None = None,
) -> tuple[list[Finding], dict[str, Any]]:
    """Enforce zero author_only secret leaks in companion prompt Markdown files."""
    findings: list[Finding] = []
    for mp in missing_expected_paths or []:
        findings.append(
            Finding(
                check="prompt_secret_scan",
                severity="error",
                code="missing_companion_prompt_file",
                record_id=mp.name,
                file=str(mp),
                path="$",
                message=f"Expected companion prompt file missing: {mp}",
            )
        )

    for p in prompt_paths:
        if not p.exists():
            findings.append(
                Finding(
                    check="prompt_secret_scan",
                    severity="error",
                    code="missing_companion_prompt_file",
                    record_id=p.name,
                    file=str(p),
                    path="$",
                    message=f"Prompt file not found: {p}",
                )
            )
            continue
        lines = p.read_text(encoding="utf-8").splitlines()
        for lineno, line in enumerate(lines, start=1):
            for pat, tag in PROMPT_AUTHOR_ONLY_SECRET_PATTERNS:
                m = pat.search(line)
                if m:
                    findings.append(
                        Finding(
                            check="prompt_secret_scan",
                            severity="error",
                            code="prompt_author_only_secret_leak",
                            record_id=p.name,
                            file=str(p),
                            path=f"line:{lineno}",
                            message=(
                                f"Prompt {p.name} leaks author_only secret ({tag}: {m.group(0)!r}) "
                                f"at line {lineno}"
                            ),
                        )
                    )

    return findings, {
        "present": len(prompt_paths) > 0 or bool(missing_expected_paths),
        "files_checked": len(prompt_paths),
        "missing_files": len(missing_expected_paths or []),
        "error_count": len(findings),
    }


def _load_prompt_loader_cls(prompt_loader_path: Path | None = None) -> type[Any]:
    """Dynamically load PromptLoader from backend/aria/runtime/prompt_loader.py using stdlib only."""
    repo_root = Path(__file__).resolve().parents[3]
    target = prompt_loader_path or (repo_root / "backend" / "aria" / "runtime" / "prompt_loader.py")
    if not target.exists():
        raise FileNotFoundError(f"PromptLoader module not found: {target}")
    mod_name = "aria_validation_prompt_loader"
    if mod_name in sys.modules:
        return sys.modules[mod_name].PromptLoader
    spec = importlib.util.spec_from_file_location(mod_name, target)
    if spec is None or spec.loader is None:
        raise ImportError(f"Could not create module spec for {target}")
    mod = importlib.util.module_from_spec(spec)
    sys.modules[mod_name] = mod
    spec.loader.exec_module(mod)
    return mod.PromptLoader


def check_prompt_budget_guard(
    characters_dir: Path,
    *,
    skills_dir: Path | None = None,
    prompt_loader_path: Path | None = None,
    max_chars: int = PROMPT_BUDGET_MAX_CHARS,
) -> tuple[list[Finding], dict[str, Any]]:
    """Verify all 3 companion prompt bundles fit within PromptLoader max_chars=8000 with all 4 skills."""
    findings: list[Finding] = []
    repo_root = Path(__file__).resolve().parents[3]
    resolved_skills = skills_dir or (repo_root / "skills")
    try:
        prompt_loader_cls = _load_prompt_loader_cls(prompt_loader_path)
    except Exception as exc:  # noqa: BLE001
        findings.append(
            Finding(
                check="prompt_budget_guard",
                severity="error",
                code="prompt_loader_unavailable",
                record_id="prompt_loader",
                file=str(prompt_loader_path or ""),
                path="$",
                message=f"Failed to load PromptLoader: {exc}",
            )
        )
        return findings, {"present": False, "by_companion": {}, "error_count": len(findings)}

    by_comp: dict[str, dict[str, Any]] = {}
    skills = list(PROMPT_ALL_FOUR_SKILLS)
    for who in ("aria", "ember", "lyra"):
        pdir = characters_dir / who / "prompts"
        loader = prompt_loader_cls(pdir, resolved_skills)
        built_0 = loader.build_system_prompt([], max_chars=max_chars)
        built_4 = loader.build_system_prompt(skills, max_chars=max_chars)
        raw_4 = loader.build_system_prompt(skills, max_chars=1_000_000)
        trunc_0 = "...[truncated]" in built_0 or len(built_0) > max_chars
        trunc_4 = "...[truncated]" in built_4 or len(built_4) > max_chars or len(raw_4) > max_chars
        by_comp[who] = {
            "0_skills_chars": len(built_0),
            "0_skills_truncated": trunc_0,
            "4_skills_raw_chars": len(raw_4),
            "4_skills_chars": len(built_4),
            "4_skills_truncated": trunc_4,
            "headroom_chars": max_chars - len(raw_4),
        }
        if trunc_4 or trunc_0:
            findings.append(
                Finding(
                    check="prompt_budget_guard",
                    severity="error",
                    code="prompt_budget_overflow",
                    record_id=f"char.{who}",
                    file=str(pdir),
                    path="$",
                    message=(
                        f"Companion {who} prompts exceed PromptLoader max_chars={max_chars} budget: "
                        f"0-skills={len(built_0)} (trunc={trunc_0}), "
                        f"4-skills raw={len(raw_4)} / built={len(built_4)} (trunc={trunc_4})"
                    ),
                )
            )

    return findings, {
        "present": True,
        "max_chars": max_chars,
        "skills": skills,
        "by_companion": by_comp,
        "error_count": len(findings),
    }


def check_prompt_file_budget_regression(
    behavior_file: Path,
    *,
    skills_dir: Path | None = None,
    prompt_loader_path: Path | None = None,
    max_chars: int = PROMPT_BUDGET_MAX_CHARS,
) -> tuple[list[Finding], dict[str, Any]]:
    """Evaluate a standalone BEHAVIOR.md fixture through PromptLoader against max_chars=8000."""
    findings: list[Finding] = []
    repo_root = Path(__file__).resolve().parents[3]
    resolved_skills = skills_dir or (repo_root / "skills")
    prompt_loader_cls = _load_prompt_loader_cls(prompt_loader_path)
    with tempfile.TemporaryDirectory() as tmpdir:
        tmp_path = Path(tmpdir)
        (tmp_path / "BEHAVIOR.md").write_text(behavior_file.read_text(encoding="utf-8"), encoding="utf-8")
        loader = prompt_loader_cls(tmp_path, resolved_skills)
        built_4 = loader.build_system_prompt(list(PROMPT_ALL_FOUR_SKILLS), max_chars=max_chars)
        raw_4 = loader.build_system_prompt(list(PROMPT_ALL_FOUR_SKILLS), max_chars=1_000_000)
        trunc_4 = "...[truncated]" in built_4 or len(built_4) > max_chars or len(raw_4) > max_chars
        if trunc_4:
            findings.append(
                Finding(
                    check="prompt_budget_guard",
                    severity="error",
                    code="prompt_budget_overflow",
                    record_id=behavior_file.name,
                    file=str(behavior_file),
                    path="$",
                    message=(
                        f"Prompt fixture {behavior_file.name} overflows PromptLoader(4 skills, max_chars={max_chars}): "
                        f"raw={len(raw_4)} chars, built={len(built_4)} chars (truncated=True)"
                    ),
                )
            )
    return findings, {
        "present": True,
        "raw_4_chars": len(raw_4),
        "built_4_chars": len(built_4),
        "error_count": len(findings),
    }


def run_all_graph_and_state_checks(
    records: list[ExtractedRecord],
    *,
    mode: str = "full",
    strict_refs: bool = False,
    registered_props: frozenset[str] = DEFAULT_REGISTERED_PROPS,
    extra_known_ids: set[str] | None = None,
    allowed_prefixes: tuple[str, ...] = CANON_PREFIXES,
    allowed_predicate_ops: frozenset[str] = DEFAULT_ALLOWED_PREDICATE_OPS,
    allowed_effect_ops: frozenset[str] = DEFAULT_ALLOWED_EFFECT_OPS,
    slice_path: Path | None = None,
    adapter_mapping_path: Path | None = None,
    characters_dir: Path | None = None,
) -> dict[str, Any]:
    """Run all corpus graph, state, safety, privacy, fallback, Wave 5 cross-domain & inventory checks."""
    findings: list[Finding] = []
    findings.extend(check_duplicate_ids(records, allowed_prefixes=allowed_prefixes))
    ref_findings, deferred_refs = check_broken_references(
        records,
        registered_props=registered_props,
        extra_known_ids=extra_known_ids,
        mode=mode,
        strict_refs=strict_refs,
    )
    findings.extend(ref_findings)
    findings.extend(check_illegal_state_transitions(records))
    findings.extend(check_graph_reachability_and_softlocks(records))
    findings.extend(check_missing_fallbacks(records))
    findings.extend(check_non_idempotent_rewards(records))
    findings.extend(check_dead_speaker_guard(records))
    findings.extend(check_private_knowledge_leakage(records))
    findings.extend(
        check_unsafe_operations(
            records,
            allowed_predicate_ops=allowed_predicate_ops,
            allowed_effect_ops=allowed_effect_ops,
        )
    )

    # Wave 5 deep cross-domain audits
    dlg_findings, dlg_summary = check_per_companion_dialogue_quality(records, mode=mode)
    findings.extend(dlg_findings)
    sync_findings, sync_summary = check_anim_audio_bidirectional_sync(records)
    findings.extend(sync_findings)
    inter_life_findings, inter_life_summary = check_interaction_life_separation(records)
    findings.extend(inter_life_findings)
    dyn_findings, dyn_summary = check_dynamic_zero_mod_and_epistemic(records)
    findings.extend(dyn_findings)

    # Post-review closed-invariant audits
    pro_spoiler_findings, pro_spoiler_summary = check_prologue_spoiler_leaks(records)
    findings.extend(pro_spoiler_findings)
    jargon_findings, jargon_summary = check_player_facing_fourth_wall_jargon(records)
    findings.extend(jargon_findings)
    grief_findings, grief_summary = check_canonical_grief_opt_out(records)
    findings.extend(grief_findings)

    slice_summary: dict[str, Any] = {"present": False}
    if slice_path is not None and slice_path.exists():
        known_ids = {r.record_id for r in records} | set(registered_props)
        if extra_known_ids:
            known_ids |= extra_known_ids
        slice_findings, slice_summary = check_playable_slice_integrity(slice_path, known_ids, records)
        findings.extend(slice_findings)

    adapter_summary: dict[str, Any] = {"present": False}
    if adapter_mapping_path is not None:
        adapter_findings, adapter_summary = check_adapter_mapping_coverage(adapter_mapping_path)
        findings.extend(adapter_findings)

    prompt_secret_summary: dict[str, Any] = {"present": False}
    prompt_budget_summary: dict[str, Any] = {"present": False}
    if characters_dir is not None:
        prompt_files, missing_prompts = discover_companion_prompt_files(characters_dir)
        prompt_findings, prompt_secret_summary = check_prompt_author_only_secrets(
            prompt_files,
            missing_expected_paths=missing_prompts,
        )
        findings.extend(prompt_findings)
        budget_findings, prompt_budget_summary = check_prompt_budget_guard(characters_dir)
        findings.extend(budget_findings)

    inventory = compute_unique_inventory(records)

    errors = [f for f in findings if f.severity == "error"]
    warnings = [f for f in findings if f.severity == "warning"]

    return {
        "passed": len(errors) == 0,
        "error_count": len(errors),
        "warning_count": len(warnings),
        "findings": [f.to_dict() for f in findings],
        "deferred_cross_wave_refs": deferred_refs,
        "inventory": inventory,
        "wave5_cross_domain_audits": {
            "dialogue_quality": dlg_summary,
            "anim_audio_bidirectional_sync": sync_summary,
            "interaction_life_separation": inter_life_summary,
            "dynamic_zero_mod_and_epistemic": dyn_summary,
            "playable_slice_integrity": slice_summary,
            "prologue_spoiler_leaks": pro_spoiler_summary,
            "fourth_wall_jargon": jargon_summary,
            "canonical_grief_opt_out": grief_summary,
            "adapter_mapping_coverage": adapter_summary,
            "prompt_secret_scan": prompt_secret_summary,
            "prompt_budget_guard": prompt_budget_summary,
        },
    }
