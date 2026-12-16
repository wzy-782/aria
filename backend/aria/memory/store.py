"""World-scoped SQLite memory store implementing MemoryStorePort."""

from __future__ import annotations

import hashlib
import json
import math
import re
import sqlite3
import threading
from pathlib import Path
from typing import Any

from aria.planning.sanitization import (
    detect_injection_attempt,
    filter_safe_component_summary,
    inspect_components_for_injection,
    make_evidence_id,
    sanitize_item_label,
    sanitize_untrusted_text,
    strip_private_reasoning,
)
from aria.shared.ports import EventIngestResult, MemoryRecord, MemoryStorePort, RetrievedMemory
from aria.shared.schemas import (
    SCHEMA_VERSION,
    EventImportance,
    EventType,
    EvidenceRef,
    EvidenceSource,
    GameEvent,
    GoalStatus,
    ItemStackSummary,
    RecipeSnapshot,
    WorldSnapshot,
    new_id,
    now_ms,
)

_MIGRATIONS_DIR = Path(__file__).resolve().parent / "migrations"

_IMPORTANCE_WEIGHT: dict[EventImportance, float] = {
    EventImportance.LOW: 0.2,
    EventImportance.MEDIUM: 0.55,
    EventImportance.HIGH: 0.9,
}

_RECIPE_SOURCE_PRIORITY: dict[str, int] = {
    "external_doc": 0,
    "mc_fallback": 1,
    "mcinsight": 2,
    "datapack_override": 3,
}

# General bilingual domain aliases to improve cross-language Chinese/English retrieval
# without ever matching fixture or scenario names.
_QUERY_ALIASES: dict[str, tuple[str, ...]] = {
    "盾": ("shield", "planks", "iron"),
    "盾牌": ("shield", "planks", "iron"),
    "铁": ("iron", "iron_ingot"),
    "木板": ("planks", "oak_planks", "log"),
    "面包": ("bread", "food"),
    "吃的": ("food", "bread", "cooked", "apple"),
    "食物": ("food", "bread", "cooked", "apple"),
    "补给": ("food", "bread", "provisions"),
    "村庄": ("village", "villager", "trade"),
    "村民": ("villager", "trade", "emerald"),
    "交易": ("trade", "emerald", "villager"),
    "绿宝石": ("emerald", "trade"),
    "护甲": ("armor", "chestplate", "helmet", "leggings", "boots"),
    "胸甲": ("chestplate", "armor"),
    "装备": ("equip", "armor", "sword", "shield", "chestplate"),
    "塔": ("tower", "ruin", "bookmark"),
    "遗迹": ("ruin", "tower", "structure", "bookmark"),
    "遗物": ("relic", "artifact", "mobility"),
    "死亡": ("death", "resource_loss"),
    "丢了": ("resource_loss", "death"),
    "箱子": ("container", "observed_container", "chest"),
    "配方": ("recipe",),
}

_TOKEN_RE = re.compile(r"[a-z0-9_:#\-]+|[\u4e00-\u9fff]+", re.I)


_HISTORICAL_FACT_CATEGORIES = frozenset(
    {
        "location",
        "observed_container",
        "observed_trade",
        "death",
        "resource_loss",
        "recipe",
        "machine_placed",
        "advancement",
    }
)


def _safe_fact_components(components: dict[str, Any] | None) -> dict[str, Any]:
    """Build a bounded, injection-safe structured component summary for SQLite facts."""
    if not components:
        return {}
    safe: dict[str, Any] = dict(filter_safe_component_summary(components))

    raw_potion = components.get("potion")
    if isinstance(raw_potion, dict):
        pot_out: dict[str, Any] = {}
        pid = raw_potion.get("potion_id")
        if isinstance(pid, str) and pid.strip():
            san_pid = sanitize_untrusted_text(pid, max_len=100)
            if not san_pid.had_injection and san_pid.text:
                pot_out["potion_id"] = san_pid.text
        raw_effs = raw_potion.get("effects")
        if isinstance(raw_effs, list):
            clean_effs: list[Any] = []
            for eff in raw_effs[:6]:
                if isinstance(eff, dict):
                    e_dict: dict[str, Any] = {}
                    eid = eff.get("effect_id")
                    if isinstance(eid, str) and eid.strip():
                        san_eid = sanitize_untrusted_text(eid, max_len=100)
                        if not san_eid.had_injection and san_eid.text:
                            e_dict["effect_id"] = san_eid.text
                    for num_k in ("amplifier", "duration_ticks"):
                        v = eff.get(num_k)
                        if isinstance(v, (int, float)) and not isinstance(v, bool):
                            e_dict[num_k] = v
                    if e_dict:
                        clean_effs.append(e_dict)
                elif isinstance(eff, str) and eff.strip():
                    san_e = sanitize_untrusted_text(eff, max_len=80)
                    if not san_e.had_injection and san_e.text:
                        clean_effs.append(san_e.text)
            if clean_effs:
                pot_out["effects"] = clean_effs
        if pot_out:
            safe["potion"] = pot_out

    raw_food = components.get("food")
    if isinstance(raw_food, dict):
        food_out: dict[str, Any] = {}
        for num_k in ("nutrition", "saturation"):
            v = raw_food.get(num_k)
            if isinstance(v, (int, float)) and not isinstance(v, bool):
                food_out[num_k] = v
        raw_feffs = raw_food.get("effects")
        if isinstance(raw_feffs, list):
            clean_feffs = [
                sanitize_untrusted_text(str(e), max_len=80).text
                for e in raw_feffs[:6]
                if str(e).strip() and not detect_injection_attempt(str(e))
            ]
            if clean_feffs:
                food_out["effects"] = clean_feffs
        if food_out:
            safe["food"] = food_out

    raw_attrs = components.get("attribute_modifiers")
    if isinstance(raw_attrs, list):
        clean_attrs: list[dict[str, Any]] = []
        for mod in raw_attrs[:8]:
            if not isinstance(mod, dict):
                continue
            attr_name = mod.get("attribute")
            if not isinstance(attr_name, str) or not attr_name.strip() or detect_injection_attempt(attr_name):
                continue
            entry: dict[str, Any] = {"attribute": sanitize_untrusted_text(attr_name, max_len=100).text}
            amt = mod.get("amount")
            if isinstance(amt, (int, float)) and not isinstance(amt, bool):
                entry["amount"] = amt
            for str_k in ("operation", "slot"):
                sv = mod.get(str_k)
                if isinstance(sv, str) and sv.strip() and not detect_injection_attempt(sv):
                    entry[str_k] = sanitize_untrusted_text(sv, max_len=48).text
            clean_attrs.append(entry)
        if clean_attrs:
            safe["attribute_modifiers"] = clean_attrs

    raw_custom_effs = components.get("custom_effects")
    if isinstance(raw_custom_effs, list):
        clean_ce = [
            sanitize_untrusted_text(str(e), max_len=80).text
            for e in raw_custom_effs[:6]
            if str(e).strip() and not detect_injection_attempt(str(e))
        ]
        if clean_ce:
            safe["custom_effects"] = clean_ce

    raw_cs = components.get("container_summary")
    if isinstance(raw_cs, dict):
        cs_out: dict[str, Any] = {}
        for int_k in ("occupied_slots", "total_items"):
            v = raw_cs.get(int_k)
            if isinstance(v, int) and not isinstance(v, bool):
                cs_out[int_k] = v
        if isinstance(raw_cs.get("sample_items"), list):
            sample = [
                sanitize_untrusted_text(str(x), max_len=80).text
                for x in raw_cs["sample_items"][:6]
                if str(x).strip() and not detect_injection_attempt(str(x))
            ]
            if sample:
                cs_out["sample_items"] = sample
        if cs_out:
            safe["container_summary"] = cs_out

    return safe


def _describe_stack_variant(
    stack: ItemStackSummary,
    safe_components: dict[str, Any],
    safe_ench: list[str],
    safe_label: str,
) -> tuple[str, str]:
    """Return a deterministic variant signature and concise safe descriptor tag for a stack."""
    dur_part = f"{stack.damage}/{stack.max_damage}" if stack.max_damage > 0 and stack.damage > 0 else ""
    sig_obj = {
        "components": safe_components,
        "enchantments": sorted(safe_ench),
        "durability": dur_part,
        "label": safe_label if safe_label and safe_label != stack.item_id else "",
    }
    variant_sig = json.dumps(sig_obj, ensure_ascii=False, sort_keys=True, separators=(",", ":"))

    tags: list[str] = []
    pot = safe_components.get("potion")
    if isinstance(pot, dict) and pot.get("potion_id"):
        tags.append(f"potion={pot['potion_id']}")
    elif isinstance(pot, dict) and pot.get("effects"):
        first_eff = pot["effects"][0]
        if isinstance(first_eff, dict) and first_eff.get("effect_id"):
            tags.append(f"effect={first_eff['effect_id']}")
        elif isinstance(first_eff, str):
            tags.append(f"effect={first_eff}")

    food = safe_components.get("food")
    if isinstance(food, dict) and "nutrition" in food:
        tags.append(f"food={food['nutrition']}")

    attrs = safe_components.get("attribute_modifiers")
    if isinstance(attrs, list) and attrs:
        first_attr = attrs[0]
        attr_short = str(first_attr.get("attribute", "")).split(":")[-1]
        amt = first_attr.get("amount")
        if attr_short and amt is not None:
            tags.append(f"{attr_short}={amt}")

    ceffs = safe_components.get("custom_effects")
    if isinstance(ceffs, list) and ceffs:
        tags.append(f"effect={ceffs[0]}")

    rarity = safe_components.get("rarity")
    if isinstance(rarity, str) and rarity and len(tags) < 2:
        tags.append(f"rarity={rarity}")

    if safe_ench and len(tags) < 2:
        tags.append(f"ench={','.join(safe_ench[:2])}")

    if dur_part and len(tags) < 2:
        rem = max(0, stack.max_damage - stack.damage)
        tags.append(f"dur={rem}/{stack.max_damage}")

    short_tag = "; ".join(tags)[:96]
    return variant_sig, short_tag


def _tokenize_for_retrieval(text: str) -> set[str]:
    tokens: set[str] = set()
    lowered = text.lower()
    for match in _TOKEN_RE.findall(lowered):
        if match and "\u4e00" <= match[0] <= "\u9fff":
            tokens.add(match)
            # Add Chinese character bigrams and single chars for partial matching.
            for idx in range(len(match)):
                tokens.add(match[idx])
                if idx + 1 < len(match):
                    tokens.add(match[idx : idx + 2])
        else:
            tokens.add(match)
            if ":" in match:
                tokens.update(part for part in match.split(":") if part)
            if "_" in match:
                tokens.update(part for part in match.split("_") if len(part) >= 3)
    expanded: set[str] = set(tokens)
    for alias_key, alias_vals in _QUERY_ALIASES.items():
        if alias_key in lowered:
            expanded.update(alias_vals)
    return expanded


def _score_record(
    query_tokens: set[str],
    text: str,
    timestamp_ms: int,
    importance: float,
    reference_ms: int,
) -> float:
    record_tokens = _tokenize_for_retrieval(text)
    if query_tokens and record_tokens:
        overlap = len(query_tokens & record_tokens)
        relevance = min(1.0, overlap / max(1.0, min(len(query_tokens), 6.0)))
    else:
        relevance = 0.0
    age_minutes = max(0.0, (reference_ms - timestamp_ms) / 60_000.0)
    # Smooth half-life around 2 hours so recent observations stay prioritized without erasing older milestones.
    recency = math.exp(-age_minutes / 180.0)
    clamped_imp = max(0.0, min(1.0, importance))
    return (0.45 * relevance) + (0.35 * clamped_imp) + (0.20 * recency)


class SQLiteMemoryStore:
    """SQLite-backed world-scoped memory store implementing MemoryStorePort."""

    def __init__(
        self,
        db_path: Path | str,
        *,
        dedup_window_ms: int = 60_000,
        pickup_coalesce_window_ms: int = 300_000,
        max_low_importance_episodes: int = 40,
        max_total_episodes: int = 400,
        max_dedup_entries: int = 600,
        migrations_dir: Path | None = None,
    ) -> None:
        self._db_path_str = str(db_path)
        self._db_path = None if self._db_path_str == ":memory:" else Path(db_path)
        self._dedup_window_ms = dedup_window_ms
        self._pickup_coalesce_window_ms = pickup_coalesce_window_ms
        self._max_low_importance_episodes = max_low_importance_episodes
        self._max_total_episodes = max_total_episodes
        self._max_dedup_entries = max_dedup_entries
        self._migrations_dir = migrations_dir or _MIGRATIONS_DIR
        self._lock = threading.RLock()
        self._conn: sqlite3.Connection | None = None

    def _require_conn(self) -> sqlite3.Connection:
        if self._conn is None:
            self.initialize()
        assert self._conn is not None
        return self._conn

    def initialize(self) -> None:
        with self._lock:
            if self._conn is not None:
                return
            if self._db_path is not None:
                self._db_path.parent.mkdir(parents=True, exist_ok=True)
            conn = sqlite3.connect(self._db_path_str, check_same_thread=False)
            conn.row_factory = sqlite3.Row
            conn.execute("PRAGMA foreign_keys = ON;")
            conn.execute("PRAGMA busy_timeout = 5000;")
            if self._db_path is not None:
                conn.execute("PRAGMA journal_mode = WAL;")
            self._conn = conn
            self._apply_migrations(conn)

    def _apply_migrations(self, conn: sqlite3.Connection) -> None:
        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS schema_migrations (
                version TEXT PRIMARY KEY,
                applied_at_ms INTEGER NOT NULL
            )
            """
        )
        applied = {
            row["version"]
            for row in conn.execute("SELECT version FROM schema_migrations").fetchall()
        }
        migration_files = sorted(self._migrations_dir.glob("*.sql"))
        if not migration_files:
            raise FileNotFoundError(f"No SQL migration files found in {self._migrations_dir}")
        for sql_file in migration_files:
            version = sql_file.stem
            if version in applied:
                continue
            script = sql_file.read_text(encoding="utf-8")
            with conn:
                conn.executescript(script)
                conn.execute(
                    "INSERT OR IGNORE INTO schema_migrations (version, applied_at_ms) VALUES (?, ?)",
                    (version, now_ms()),
                )

    def applied_migrations(self) -> list[str]:
        with self._lock:
            conn = self._require_conn()
            rows = conn.execute(
                "SELECT version FROM schema_migrations ORDER BY version ASC"
            ).fetchall()
            return [str(r["version"]) for r in rows]

    def close(self) -> None:
        with self._lock:
            if self._conn is not None:
                self._conn.close()
                self._conn = None

    # ------------------------------------------------------------------
    # Events: deduplication, coalescing, and setback fact invalidation
    # ------------------------------------------------------------------

    def record_events(self, events: list[GameEvent]) -> EventIngestResult:
        result = EventIngestResult()
        if not events:
            return result

        with self._lock:
            conn = self._require_conn()
            touched_scopes: set[tuple[str, str]] = set()
            with conn:
                for event in events:
                    scope = (event.save_id, event.player_uuid)
                    touched_scopes.add(scope)
                    deduped = self._ingest_single_event(conn, event, result)
                    if not deduped:
                        self._derive_facts_from_event(conn, event, result)
                for save_id, player_uuid in touched_scopes:
                    self._prune_world_memory(conn, save_id, player_uuid)
        return result

    def _ingest_single_event(
        self,
        conn: sqlite3.Connection,
        event: GameEvent,
        result: EventIngestResult,
    ) -> bool:
        save_id = event.save_id
        player_uuid = event.player_uuid
        ts = event.timestamp_ms

        # 1) Exact dedup_key check within rolling dedup window.
        existing = conn.execute(
            """
            SELECT episode_id, last_seen_ms, hit_count
            FROM event_dedup
            WHERE save_id = ? AND player_uuid = ? AND dedup_key = ?
            """,
            (save_id, player_uuid, event.dedup_key),
        ).fetchone()

        if existing is not None and (ts - int(existing["last_seen_ms"])) <= self._dedup_window_ms:
            self._coalesce_into_episode(conn, str(existing["episode_id"]), event)
            conn.execute(
                """
                UPDATE event_dedup
                SET last_seen_ms = MAX(last_seen_ms, ?), hit_count = hit_count + 1
                WHERE save_id = ? AND player_uuid = ? AND dedup_key = ?
                """,
                (ts, save_id, player_uuid, event.dedup_key),
            )
            result.deduplicated_ids.append(event.event_id)
            return True

        # 2) Secondary rolling-window coalescing for low-importance routine pickups by item_id.
        coalesce_key: str | None = None
        if event.event_type == EventType.PICKUP and event.importance == EventImportance.LOW:
            item_id = str(event.payload.get("item_id", "")).strip()
            if item_id:
                coalesce_key = f"coalesce:pickup:{item_id}"
                existing_coalesce = conn.execute(
                    """
                    SELECT episode_id, last_seen_ms
                    FROM event_dedup
                    WHERE save_id = ? AND player_uuid = ? AND dedup_key = ?
                    """,
                    (save_id, player_uuid, coalesce_key),
                ).fetchone()
                if (
                    existing_coalesce is not None
                    and (ts - int(existing_coalesce["last_seen_ms"])) <= self._pickup_coalesce_window_ms
                ):
                    ep_id = str(existing_coalesce["episode_id"])
                    self._coalesce_into_episode(conn, ep_id, event)
                    conn.execute(
                        """
                        UPDATE event_dedup
                        SET last_seen_ms = MAX(last_seen_ms, ?), hit_count = hit_count + 1
                        WHERE save_id = ? AND player_uuid = ? AND dedup_key = ?
                        """,
                        (ts, save_id, player_uuid, coalesce_key),
                    )
                    conn.execute(
                        """
                        INSERT INTO event_dedup
                            (save_id, player_uuid, dedup_key, episode_id, event_type, first_seen_ms, last_seen_ms, hit_count)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 1)
                        ON CONFLICT(save_id, player_uuid, dedup_key) DO UPDATE SET
                            episode_id = excluded.episode_id,
                            last_seen_ms = MAX(event_dedup.last_seen_ms, excluded.last_seen_ms),
                            hit_count = event_dedup.hit_count + 1
                        """,
                        (save_id, player_uuid, event.dedup_key, ep_id, event.event_type.value, ts, ts),
                    )
                    result.deduplicated_ids.append(event.event_id)
                    return True

        # 3) Fresh accepted event -> sanitize untrusted fields and store episode.
        safe_summary = self._build_safe_event_summary(event)
        safe_meta = self._sanitize_event_payload(event)
        importance = _IMPORTANCE_WEIGHT.get(event.importance, 0.5)
        pos_x = event.position.x if event.position else None
        pos_y = event.position.y if event.position else None
        pos_z = event.position.z if event.position else None

        episode_id = f"ep-{event.event_id}"
        # Guard against duplicate event_id across saves by scoping with hash suffix if needed.
        exists_ep = conn.execute(
            "SELECT 1 FROM episodes WHERE episode_id = ?", (episode_id,)
        ).fetchone()
        if exists_ep is not None:
            episode_id = f"ep-{new_id()}"

        conn.execute(
            """
            INSERT INTO episodes (
                episode_id, save_id, player_uuid, session_id, event_type, dedup_key,
                summary, provenance, dimension, pos_x, pos_y, pos_z,
                importance, occurrence_count, first_seen_ms, last_seen_ms, metadata_json
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?)
            """,
            (
                episode_id,
                save_id,
                player_uuid,
                event.session_id,
                event.event_type.value,
                event.dedup_key,
                safe_summary,
                event.provenance,
                event.dimension,
                pos_x,
                pos_y,
                pos_z,
                importance,
                ts,
                ts,
                json.dumps(safe_meta, ensure_ascii=False),
            ),
        )
        conn.execute(
            """
            INSERT INTO event_dedup
                (save_id, player_uuid, dedup_key, episode_id, event_type, first_seen_ms, last_seen_ms, hit_count)
            VALUES (?, ?, ?, ?, ?, ?, ?, 1)
            ON CONFLICT(save_id, player_uuid, dedup_key) DO UPDATE SET
                episode_id = excluded.episode_id,
                first_seen_ms = excluded.first_seen_ms,
                last_seen_ms = excluded.last_seen_ms,
                hit_count = 1
            """,
            (save_id, player_uuid, event.dedup_key, episode_id, event.event_type.value, ts, ts),
        )
        if coalesce_key is not None:
            conn.execute(
                """
                INSERT INTO event_dedup
                    (save_id, player_uuid, dedup_key, episode_id, event_type, first_seen_ms, last_seen_ms, hit_count)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1)
                ON CONFLICT(save_id, player_uuid, dedup_key) DO UPDATE SET
                    episode_id = excluded.episode_id,
                    first_seen_ms = excluded.first_seen_ms,
                    last_seen_ms = excluded.last_seen_ms,
                    hit_count = 1
                """,
                (save_id, player_uuid, coalesce_key, episode_id, event.event_type.value, ts, ts),
            )
        result.accepted_ids.append(event.event_id)
        return False

    def _coalesce_into_episode(
        self,
        conn: sqlite3.Connection,
        episode_id: str,
        event: GameEvent,
    ) -> None:
        row = conn.execute(
            """
            SELECT occurrence_count, metadata_json, summary, last_seen_ms
            FROM episodes
            WHERE episode_id = ? AND save_id = ? AND player_uuid = ?
            """,
            (episode_id, event.save_id, event.player_uuid),
        ).fetchone()
        if row is None:
            return

        new_occ = int(row["occurrence_count"]) + 1
        meta = json.loads(row["metadata_json"] or "{}")
        summary = str(row["summary"])

        if event.event_type == EventType.PICKUP:
            item_id = sanitize_untrusted_text(str(event.payload.get("item_id", "")), max_len=120).text
            added = event.payload.get("count", 1)
            try:
                added_int = max(0, int(added))
            except (TypeError, ValueError):
                added_int = 1
            prev_total = int(meta.get("total_count", meta.get("count", 0)) or 0)
            total = prev_total + added_int
            meta["total_count"] = total
            if item_id:
                meta["item_id"] = item_id
                summary = f"Picked up {item_id} x{total} (coalesced x{new_occ})"

        conn.execute(
            """
            UPDATE episodes
            SET occurrence_count = ?,
                last_seen_ms = MAX(last_seen_ms, ?),
                summary = ?,
                metadata_json = ?
            WHERE episode_id = ? AND save_id = ? AND player_uuid = ?
            """,
            (
                new_occ,
                event.timestamp_ms,
                summary,
                json.dumps(meta, ensure_ascii=False),
                episode_id,
                event.save_id,
                event.player_uuid,
            ),
        )

    def _build_safe_event_summary(self, event: GameEvent) -> str:
        san = sanitize_untrusted_text(event.summary, max_len=240)
        if event.event_type == EventType.DEATH:
            raw_cause = str(event.payload.get("cause", "")).strip()
            safe_cause = sanitize_untrusted_text(raw_cause, max_len=120).text if raw_cause else "unknown"
            if not raw_cause:
                return f"Player died (cause: unknown) in {event.dimension}"
            return f"Player died (cause: {safe_cause}) in {event.dimension}"
        if san.had_injection:
            return f"Event {event.event_type.value} recorded (untrusted directive redacted)"
        return san.text or f"Event {event.event_type.value}"

    def _sanitize_event_payload(self, event: GameEvent) -> dict[str, Any]:
        safe: dict[str, Any] = {"event_type": event.event_type.value}
        if event.event_type == EventType.PICKUP:
            item_id = sanitize_untrusted_text(str(event.payload.get("item_id", "")), max_len=120).text
            try:
                count = max(0, int(event.payload.get("count", 1)))
            except (TypeError, ValueError):
                count = 1
            if item_id:
                safe["item_id"] = item_id
            safe["count"] = count
            safe["total_count"] = count
            return safe

        if event.event_type == EventType.DEATH:
            raw_cause = str(event.payload.get("cause", "")).strip()
            safe["cause"] = sanitize_untrusted_text(raw_cause, max_len=120).text if raw_cause else "unknown"
            safe["keep_inventory"] = bool(event.payload.get("keep_inventory", False))
            if isinstance(event.payload.get("lost_items"), list):
                safe["lost_items"] = [
                    sanitize_untrusted_text(str(x), max_len=120).text
                    for x in event.payload["lost_items"][:64]
                ]
            return safe

        for key, value in event.payload.items():
            if len(safe) >= 24:
                break
            if key in ("book_text", "pages", "written_book_content", "command", "system_prompt"):
                safe[f"{key}_omitted"] = True
                continue
            if isinstance(value, (bool, int, float)):
                safe[key] = value
            elif isinstance(value, str):
                san = sanitize_untrusted_text(value, max_len=160)
                if not san.had_injection:
                    safe[key] = san.text
                else:
                    safe[f"{key}_redacted"] = True
            elif isinstance(value, list) and len(value) <= 32:
                cleaned_list: list[Any] = []
                for item in value:
                    if isinstance(item, (bool, int, float)):
                        cleaned_list.append(item)
                    elif isinstance(item, str):
                        san = sanitize_untrusted_text(item, max_len=120)
                        if not san.had_injection:
                            cleaned_list.append(san.text)
                safe[key] = cleaned_list
        return safe

    def _derive_facts_from_event(
        self,
        conn: sqlite3.Connection,
        event: GameEvent,
        result: EventIngestResult,
    ) -> None:
        save_id = event.save_id
        player_uuid = event.player_uuid
        ts = event.timestamp_ms

        if event.event_type in (EventType.LOCATION_BOOKMARK, EventType.DISCOVERY):
            raw_label = str(event.payload.get("label") or event.payload.get("name") or "")
            san_label = sanitize_untrusted_text(raw_label, max_len=120)
            san_summary = sanitize_untrusted_text(event.summary, max_len=200)
            label = "" if san_label.had_injection else san_label.text
            summary = (
                f"Bookmarked location {label} in {event.dimension}"
                if label and event.event_type == EventType.LOCATION_BOOKMARK
                else (san_summary.text if not san_summary.had_injection else f"Observed location in {event.dimension}")
            )
            meta: dict[str, Any] = {
                "label": label or event.dedup_key,
                "dimension": event.dimension,
                "event_type": event.event_type.value,
                "dedup_key": event.dedup_key,
            }
            if event.position is not None:
                meta["position"] = {
                    "x": event.position.x,
                    "y": event.position.y,
                    "z": event.position.z,
                }
            if event.payload.get("distance_blocks") is not None:
                try:
                    meta["distance_blocks"] = float(event.payload["distance_blocks"])
                except (TypeError, ValueError):
                    pass
            fact_key = f"location:{event.dedup_key}"
            self._upsert_fact_row(
                conn,
                save_id=save_id,
                player_uuid=player_uuid,
                fact_key=fact_key,
                fact_id=make_evidence_id("loc", event.dedup_key),
                category="location",
                summary=summary,
                provenance=event.provenance,
                verified=True,
                importance=max(0.7, _IMPORTANCE_WEIGHT.get(event.importance, 0.7)),
                observed_at_ms=ts,
                metadata=meta,
            )

        elif event.event_type in (EventType.DEATH, EventType.RESOURCE_LOSS):
            safe_summary = self._build_safe_event_summary(event)
            safe_meta = self._sanitize_event_payload(event)
            fact_key = f"setback:{event.event_type.value}:{event.dedup_key}"
            self._upsert_fact_row(
                conn,
                save_id=save_id,
                player_uuid=player_uuid,
                fact_key=fact_key,
                fact_id=make_evidence_id("evt", f"{event.event_type.value}_{event.dedup_key}"),
                category=event.event_type.value,
                summary=safe_summary,
                provenance=event.provenance,
                verified=True,
                importance=0.9,
                observed_at_ms=ts,
                metadata=safe_meta,
            )
            invalidated = self._invalidate_facts_on_loss(conn, event)
            result.invalidated_fact_ids.extend(invalidated)

        elif event.event_type == EventType.TRADE_OBSERVED:
            raw_prof = str(event.payload.get("villager_profession", "villager"))
            raw_loc = str(event.payload.get("location_label", ""))
            safe_prof = sanitize_untrusted_text(raw_prof, max_len=64).text or "villager"
            san_loc = sanitize_untrusted_text(raw_loc, max_len=80)
            loc_text = "" if san_loc.had_injection else san_loc.text
            inputs = event.payload.get("inputs")
            output = event.payload.get("output")
            if isinstance(inputs, list) and inputs and isinstance(output, dict) and output.get("item_id"):
                clean_inputs: list[dict[str, Any]] = []
                for inp in inputs[:4]:
                    if isinstance(inp, dict) and inp.get("item_id"):
                        clean_inputs.append(
                            {
                                "item_id": sanitize_untrusted_text(str(inp["item_id"]), max_len=120).text,
                                "count": max(1, int(inp.get("count", 1))),
                            }
                        )
                out_id = sanitize_untrusted_text(str(output["item_id"]), max_len=120).text
                out_count = max(1, int(output.get("count", 1)))
                if clean_inputs and out_id:
                    trade_id = sanitize_untrusted_text(
                        str(event.payload.get("trade_id") or event.dedup_key), max_len=120
                    ).text
                    uses = max(0, int(event.payload.get("uses", 0)))
                    max_uses = max(1, int(event.payload.get("max_uses", 12)))
                    inputs_desc = " + ".join(f"{i['item_id']} x{i['count']}" for i in clean_inputs)
                    loc_part = f" at {loc_text}" if loc_text else ""
                    summary = (
                        f"observed_trade({safe_prof}{loc_part}): {inputs_desc} -> "
                        f"{out_id} x{out_count} (uses {uses}/{max_uses})"
                    )
                    self._upsert_fact_row(
                        conn,
                        save_id=save_id,
                        player_uuid=player_uuid,
                        fact_key=f"trade:{trade_id}",
                        fact_id=make_evidence_id("trd", trade_id),
                        category="observed_trade",
                        summary=summary,
                        provenance="observed_trade",
                        verified=True,
                        importance=0.8,
                        observed_at_ms=ts,
                        metadata={
                            "trade_id": trade_id,
                            "villager_profession": safe_prof,
                            "location_label": loc_text,
                            "inputs": clean_inputs,
                            "output": {"item_id": out_id, "count": out_count, "enchantments": []},
                            "uses": uses,
                            "max_uses": max_uses,
                            "provenance": "observed_trade",
                        },
                    )

        elif event.event_type == EventType.CONTAINER_OBSERVED:
            container_id = sanitize_untrusted_text(
                str(event.payload.get("container_id") or event.dedup_key), max_len=120
            ).text
            san_label = sanitize_untrusted_text(str(event.payload.get("label") or container_id), max_len=80)
            label_text = container_id if san_label.had_injection else (san_label.text or container_id)
            raw_items = event.payload.get("items")
            if isinstance(raw_items, list):
                for entry in raw_items[:64]:
                    if not isinstance(entry, dict) or not entry.get("item_id"):
                        continue
                    item_id = sanitize_untrusted_text(str(entry["item_id"]), max_len=120).text
                    count = max(0, int(entry.get("count", 0)))
                    if not item_id or count <= 0:
                        continue
                    summary = (
                        f"observed_container({label_text}): {item_id} x{count} "
                        f"(previously observed, not carried)"
                    )
                    self._upsert_fact_row(
                        conn,
                        save_id=save_id,
                        player_uuid=player_uuid,
                        fact_key=f"container:{container_id}:{item_id}",
                        fact_id=make_evidence_id("cnt", f"{container_id}_{item_id}"),
                        category="observed_container",
                        summary=summary,
                        provenance="observed_container",
                        verified=True,
                        importance=0.55,
                        observed_at_ms=ts,
                        metadata={
                            "container_id": container_id,
                            "label": label_text,
                            "dimension": event.dimension,
                            "item_id": item_id,
                            "count": count,
                            "provenance": "observed_container",
                        },
                    )

        elif event.event_type in (EventType.MACHINE_PLACED, EventType.ADVANCEMENT):
            san_summary = sanitize_untrusted_text(event.summary, max_len=200)
            if not san_summary.had_injection and san_summary.text:
                fact_key = f"{event.event_type.value}:{event.dedup_key}"
                self._upsert_fact_row(
                    conn,
                    save_id=save_id,
                    player_uuid=player_uuid,
                    fact_key=fact_key,
                    fact_id=make_evidence_id("evt", event.dedup_key),
                    category=event.event_type.value,
                    summary=san_summary.text,
                    provenance=event.provenance,
                    verified=True,
                    importance=0.75,
                    observed_at_ms=ts,
                    metadata=self._sanitize_event_payload(event),
                )

    def _invalidate_facts_on_loss(
        self,
        conn: sqlite3.Connection,
        event: GameEvent,
    ) -> list[str]:
        save_id = event.save_id
        player_uuid = event.player_uuid
        raw_lost = event.payload.get("lost_items")
        lost_ids: set[str] = set()
        if isinstance(raw_lost, list):
            for entry in raw_lost:
                if isinstance(entry, str) and entry.strip():
                    lost_ids.add(entry.strip())
                elif isinstance(entry, dict) and entry.get("item_id"):
                    lost_ids.add(str(entry["item_id"]).strip())

        invalidated: list[str] = []
        reason = f"invalidated_by_{event.event_type.value}"

        if lost_ids:
            rows = conn.execute(
                """
                SELECT fact_key, fact_id, category, metadata_json
                FROM facts
                WHERE save_id = ? AND player_uuid = ? AND active = 1
                  AND category IN ('carried_inventory', 'equipment')
                """,
                (save_id, player_uuid),
            ).fetchall()
            for row in rows:
                meta = json.loads(row["metadata_json"] or "{}")
                if meta.get("item_id") in lost_ids:
                    conn.execute(
                        """
                        UPDATE facts
                        SET active = 0, invalidated_reason = ?, updated_at_ms = ?
                        WHERE save_id = ? AND player_uuid = ? AND fact_key = ?
                        """,
                        (reason, event.timestamp_ms, save_id, player_uuid, row["fact_key"]),
                    )
                    invalidated.append(str(row["fact_id"]))
            return invalidated

        # If death without keep_inventory, or general resource_loss without specific lost_items,
        # invalidate all currently cached carried/equipment facts until next snapshot reconfirms.
        keep_inv = bool(event.payload.get("keep_inventory", False))
        if event.event_type == EventType.DEATH and keep_inv:
            return invalidated

        rows = conn.execute(
            """
            SELECT fact_key, fact_id
            FROM facts
            WHERE save_id = ? AND player_uuid = ? AND active = 1
              AND category IN ('carried_inventory', 'equipment')
            """,
            (save_id, player_uuid),
        ).fetchall()
        for row in rows:
            conn.execute(
                """
                UPDATE facts
                SET active = 0, invalidated_reason = ?, updated_at_ms = ?
                WHERE save_id = ? AND player_uuid = ? AND fact_key = ?
                """,
                (reason, event.timestamp_ms, save_id, player_uuid, row["fact_key"]),
            )
            invalidated.append(str(row["fact_id"]))
        return invalidated

    def _prune_world_memory(
        self,
        conn: sqlite3.Connection,
        save_id: str,
        player_uuid: str,
    ) -> None:
        # 1) Bound low-importance episodes (routine pickups/noise).
        conn.execute(
            """
            DELETE FROM episodes
            WHERE episode_id IN (
                SELECT episode_id FROM episodes
                WHERE save_id = ? AND player_uuid = ? AND importance <= 0.3
                ORDER BY last_seen_ms DESC
                LIMIT -1 OFFSET ?
            )
            """,
            (save_id, player_uuid, self._max_low_importance_episodes),
        )
        # 2) Bound total episodes per world.
        conn.execute(
            """
            DELETE FROM episodes
            WHERE episode_id IN (
                SELECT episode_id FROM episodes
                WHERE save_id = ? AND player_uuid = ?
                ORDER BY importance DESC, last_seen_ms DESC
                LIMIT -1 OFFSET ?
            )
            """,
            (save_id, player_uuid, self._max_total_episodes),
        )
        # 3) Bound event_dedup rows per world.
        conn.execute(
            """
            DELETE FROM event_dedup
            WHERE save_id = ? AND player_uuid = ? AND dedup_key IN (
                SELECT dedup_key FROM event_dedup
                WHERE save_id = ? AND player_uuid = ?
                ORDER BY last_seen_ms DESC
                LIMIT -1 OFFSET ?
            )
            """,
            (save_id, player_uuid, save_id, player_uuid, self._max_dedup_entries),
        )

    # ------------------------------------------------------------------
    # Snapshot facts & stale fact invalidation
    # ------------------------------------------------------------------

    def record_snapshot_facts(self, snapshot: WorldSnapshot) -> list[EvidenceRef]:
        evidence: list[EvidenceRef] = []
        save_id = snapshot.save_id
        player_uuid = snapshot.player_uuid
        ts = snapshot.captured_at_ms

        with self._lock:
            conn = self._require_conn()
            with conn:
                # 1) Carried inventory (authoritative for what is carried right now).
                # Preserve distinct identical-ID stacks with differing components/enchantments/durability
                # instead of collapsing them into a single row and losing differentiating traits.
                grouped_by_item: dict[str, dict[str, dict[str, Any]]] = {}
                for stack in snapshot.inventory:
                    if stack.count <= 0:
                        continue
                    safe_label = sanitize_item_label(stack.item_id, stack.display_name)
                    had_inj = inspect_components_for_injection(stack.components)
                    safe_components = _safe_fact_components(stack.components)
                    safe_ench = [
                        sanitize_untrusted_text(e, max_len=80).text
                        for e in stack.enchantments[:16]
                        if not detect_injection_attempt(e)
                    ]
                    variant_sig, short_tag = _describe_stack_variant(
                        stack, safe_components, safe_ench, safe_label
                    )
                    variants = grouped_by_item.setdefault(stack.item_id, {})
                    bucket = variants.get(variant_sig)
                    if bucket is None:
                        variants[variant_sig] = {
                            "stack": stack,
                            "count": stack.count,
                            "safe_label": safe_label,
                            "had_inj": had_inj,
                            "safe_components": safe_components,
                            "safe_ench": safe_ench,
                            "short_tag": short_tag,
                        }
                    else:
                        bucket["count"] += stack.count
                        bucket["had_inj"] = bucket["had_inj"] or had_inj

                current_carried_keys: set[str] = set()
                for item_id, variants in grouped_by_item.items():
                    multi_variant = len(variants) > 1
                    for var_idx, (variant_sig, entry) in enumerate(variants.items()):
                        stack = entry["stack"]
                        total_count = int(entry["count"])
                        safe_label = str(entry["safe_label"])
                        had_book_injection = bool(entry["had_inj"])
                        safe_components = dict(entry["safe_components"])
                        safe_ench = list(entry["safe_ench"])
                        short_tag = str(entry["short_tag"])

                        if multi_variant:
                            digest = hashlib.sha1(variant_sig.encode("utf-8")).hexdigest()[:6]
                            fact_key = f"carried:{item_id}#{digest}"
                            fact_id = make_evidence_id("inv", f"{item_id}_{digest}")
                        else:
                            fact_key = f"carried:{item_id}"
                            fact_id = make_evidence_id("inv", item_id)
                        current_carried_keys.add(fact_key)

                        summary = f"carried {item_id} x{total_count}"
                        if short_tag:
                            summary += f" [{short_tag}]"
                        elif multi_variant:
                            summary += f" [variant #{var_idx + 1}]"
                        if had_book_injection:
                            summary += " (untrusted item text omitted)"

                        meta: dict[str, Any] = {
                            "item_id": item_id,
                            "display_name": safe_label,
                            "count": total_count,
                            "enchantments": safe_ench,
                            "components": safe_components,
                            "had_untrusted_directive": had_book_injection,
                            "provenance": "carried",
                        }
                        if stack.max_damage > 0:
                            meta["damage"] = stack.damage
                            meta["max_damage"] = stack.max_damage
                        if multi_variant:
                            meta["variant_index"] = var_idx

                        self._upsert_fact_row(
                            conn,
                            save_id=save_id,
                            player_uuid=player_uuid,
                            fact_key=fact_key,
                            fact_id=fact_id,
                            category="carried_inventory",
                            summary=summary,
                            provenance="snapshot",
                            verified=True,
                            importance=0.68 if (multi_variant or safe_components) else 0.65,
                            observed_at_ms=ts,
                            metadata=meta,
                        )
                        evidence.append(
                            EvidenceRef(
                                evidence_id=fact_id,
                                source=EvidenceSource.SNAPSHOT,
                                fact=summary,
                                freshness_ms=0,
                                verified=True,
                            )
                        )

                # Invalidate carried items that are no longer in the fresh snapshot.
                existing_carried = conn.execute(
                    """
                    SELECT fact_key FROM facts
                    WHERE save_id = ? AND player_uuid = ? AND category = 'carried_inventory' AND active = 1
                    """,
                    (save_id, player_uuid),
                ).fetchall()
                for row in existing_carried:
                    if row["fact_key"] not in current_carried_keys:
                        conn.execute(
                            """
                            UPDATE facts
                            SET active = 0, invalidated_reason = 'absent_from_current_snapshot', updated_at_ms = ?
                            WHERE save_id = ? AND player_uuid = ? AND fact_key = ?
                            """,
                            (ts, save_id, player_uuid, row["fact_key"]),
                        )

                # 2) Equipment slots (authoritative for currently equipped items).
                slots: tuple[tuple[str, ItemStackSummary | None], ...] = (
                    ("main_hand", snapshot.equipment.main_hand),
                    ("off_hand", snapshot.equipment.off_hand),
                    ("head", snapshot.equipment.head),
                    ("chest", snapshot.equipment.chest),
                    ("legs", snapshot.equipment.legs),
                    ("feet", snapshot.equipment.feet),
                )
                for slot_name, stack in slots:
                    fact_key = f"equip:{slot_name}"
                    fact_id = f"ev-eq-{slot_name}"
                    if stack is None or stack.count <= 0:
                        conn.execute(
                            """
                            UPDATE facts
                            SET active = 0, invalidated_reason = 'slot_empty_in_current_snapshot', updated_at_ms = ?
                            WHERE save_id = ? AND player_uuid = ? AND fact_key = ? AND active = 1
                            """,
                            (ts, save_id, player_uuid, fact_key),
                        )
                        continue
                    safe_label = sanitize_item_label(stack.item_id, stack.display_name)
                    had_inj = inspect_components_for_injection(stack.components)
                    summary = f"equipped {slot_name}: {stack.item_id}"
                    if stack.enchantments:
                        safe_ench = [
                            sanitize_untrusted_text(e, max_len=60).text
                            for e in stack.enchantments[:8]
                            if not detect_injection_attempt(e)
                        ]
                        if safe_ench:
                            summary += f" [{', '.join(safe_ench)}]"
                    self._upsert_fact_row(
                        conn,
                        save_id=save_id,
                        player_uuid=player_uuid,
                        fact_key=fact_key,
                        fact_id=fact_id,
                        category="equipment",
                        summary=summary,
                        provenance="snapshot",
                        verified=True,
                        importance=0.7,
                        observed_at_ms=ts,
                        metadata={
                            "slot": slot_name,
                            "item_id": stack.item_id,
                            "display_name": safe_label,
                            "damage": stack.damage,
                            "max_damage": stack.max_damage,
                            "enchantments": [
                                sanitize_untrusted_text(e, max_len=60).text
                                for e in stack.enchantments[:16]
                                if not detect_injection_attempt(e)
                            ],
                            "had_untrusted_directive": had_inj,
                        },
                    )
                    evidence.append(
                        EvidenceRef(
                            evidence_id=fact_id,
                            source=EvidenceSource.SNAPSHOT,
                            fact=summary,
                            freshness_ms=0,
                            verified=True,
                        )
                    )

                # 2b) Equipped Curios / accessory slots (authoritative for worn modded accessories).
                current_accessory_keys: set[str] = set()
                for acc_idx, acc in enumerate(snapshot.equipment.accessories[:32]):
                    if acc is None or acc.count <= 0:
                        continue
                    safe_label = sanitize_item_label(acc.item_id, acc.display_name)
                    had_inj = inspect_components_for_injection(acc.components)
                    safe_components = _safe_fact_components(acc.components)
                    safe_ench = [
                        sanitize_untrusted_text(e, max_len=60).text
                        for e in acc.enchantments[:16]
                        if not detect_injection_attempt(e)
                    ]
                    raw_curio_slot = str(safe_components.get("curio_slot") or "").strip()
                    slot_token = raw_curio_slot or f"slot{acc_idx}"
                    fact_key = f"equip:accessory:{slot_token}:{acc.item_id}"
                    id_seed = f"{slot_token}_{acc.item_id}"
                    if fact_key in current_accessory_keys:
                        fact_key = f"{fact_key}#{acc_idx}"
                        id_seed = f"{id_seed}_{acc_idx}"
                    current_accessory_keys.add(fact_key)
                    fact_id = make_evidence_id("acc", id_seed)

                    slot_display = f"curio:{raw_curio_slot}" if raw_curio_slot else f"accessory#{acc_idx}"
                    _, short_tag = _describe_stack_variant(acc, safe_components, safe_ench, safe_label)
                    name_part = f" ({safe_label})" if safe_label and safe_label != acc.item_id else ""
                    summary = f"equipped accessory {slot_display}: {acc.item_id}{name_part}"
                    if short_tag:
                        summary += f" [{short_tag}]"
                    if had_inj:
                        summary += " (untrusted item text omitted)"

                    self._upsert_fact_row(
                        conn,
                        save_id=save_id,
                        player_uuid=player_uuid,
                        fact_key=fact_key,
                        fact_id=fact_id,
                        category="equipment",
                        summary=summary,
                        provenance="snapshot",
                        verified=True,
                        importance=0.72,
                        observed_at_ms=ts,
                        metadata={
                            "slot": slot_display,
                            "curio_slot": raw_curio_slot,
                            "is_accessory": True,
                            "item_id": acc.item_id,
                            "display_name": safe_label,
                            "damage": acc.damage,
                            "max_damage": acc.max_damage,
                            "enchantments": safe_ench,
                            "components": safe_components,
                            "had_untrusted_directive": had_inj,
                        },
                    )
                    evidence.append(
                        EvidenceRef(
                            evidence_id=fact_id,
                            source=EvidenceSource.SNAPSHOT,
                            fact=summary,
                            freshness_ms=0,
                            verified=True,
                        )
                    )

                existing_accessories = conn.execute(
                    """
                    SELECT fact_key FROM facts
                    WHERE save_id = ? AND player_uuid = ? AND category = 'equipment'
                      AND active = 1 AND fact_key LIKE 'equip:accessory:%'
                    """,
                    (save_id, player_uuid),
                ).fetchall()
                for row in existing_accessories:
                    if row["fact_key"] not in current_accessory_keys:
                        conn.execute(
                            """
                            UPDATE facts
                            SET active = 0, invalidated_reason = 'accessory_absent_from_current_snapshot', updated_at_ms = ?
                            WHERE save_id = ? AND player_uuid = ? AND fact_key = ?
                            """,
                            (ts, save_id, player_uuid, row["fact_key"]),
                        )

                # 3) Player vitals & environment.
                ps = snapshot.player_state
                food_summary = f"player food_level={ps.food_level}/20 saturation={ps.saturation:.1f}"
                self._upsert_fact_row(
                    conn,
                    save_id=save_id,
                    player_uuid=player_uuid,
                    fact_key="state:food",
                    fact_id="ev-state-food",
                    category="player_state",
                    summary=food_summary,
                    provenance="snapshot",
                    verified=True,
                    importance=0.75 if ps.food_level <= 10 else 0.45,
                    observed_at_ms=ts,
                    metadata={"food_level": ps.food_level, "saturation": ps.saturation},
                )
                evidence.append(
                    EvidenceRef(
                        evidence_id="ev-state-food",
                        source=EvidenceSource.SNAPSHOT,
                        fact=food_summary,
                        freshness_ms=0,
                        verified=True,
                    )
                )

                health_summary = f"player health={ps.health:.1f}/{ps.max_health:.1f} xp_level={ps.xp_level}"
                self._upsert_fact_row(
                    conn,
                    save_id=save_id,
                    player_uuid=player_uuid,
                    fact_key="state:health",
                    fact_id="ev-state-health",
                    category="player_state",
                    summary=health_summary,
                    provenance="snapshot",
                    verified=True,
                    importance=0.85 if ps.health <= ps.max_health * 0.5 else 0.45,
                    observed_at_ms=ts,
                    metadata={
                        "health": ps.health,
                        "max_health": ps.max_health,
                        "xp_level": ps.xp_level,
                        "in_combat": ps.in_combat,
                    },
                )
                evidence.append(
                    EvidenceRef(
                        evidence_id="ev-state-health",
                        source=EvidenceSource.SNAPSHOT,
                        fact=health_summary,
                        freshness_ms=0,
                        verified=True,
                    )
                )

                day_label = "day" if snapshot.is_day else "night"
                env_summary = f"dimension={snapshot.dimension} biome={snapshot.biome} time={day_label}"
                self._upsert_fact_row(
                    conn,
                    save_id=save_id,
                    player_uuid=player_uuid,
                    fact_key="state:env",
                    fact_id="ev-state-env",
                    category="player_state",
                    summary=env_summary,
                    provenance="snapshot",
                    verified=True,
                    importance=0.45,
                    observed_at_ms=ts,
                    metadata={
                        "dimension": snapshot.dimension,
                        "biome": snapshot.biome,
                        "is_day": snapshot.is_day,
                        "time_of_day": snapshot.time_of_day,
                    },
                )
                evidence.append(
                    EvidenceRef(
                        evidence_id="ev-state-env",
                        source=EvidenceSource.SNAPSHOT,
                        fact=env_summary,
                        freshness_ms=0,
                        verified=True,
                    )
                )

                # 4) Nearby summary.
                nb = snapshot.nearby_summary
                nb_parts: list[str] = []
                if nb.hostiles_nearby:
                    nb_parts.append("hostiles_nearby=true")
                if nb.nearby_blocks_of_interest:
                    safe_blocks = [
                        sanitize_untrusted_text(b, max_len=80).text
                        for b in nb.nearby_blocks_of_interest[:16]
                        if not detect_injection_attempt(b)
                    ]
                    if safe_blocks:
                        nb_parts.append("blocks=" + ",".join(safe_blocks))
                if nb.nearby_entities:
                    safe_ents = [
                        sanitize_untrusted_text(e, max_len=80).text
                        for e in nb.nearby_entities[:16]
                        if not detect_injection_attempt(e)
                    ]
                    if safe_ents:
                        nb_parts.append("entities=" + ",".join(safe_ents))
                if nb_parts:
                    nb_summary = "nearby: " + "; ".join(nb_parts)
                    self._upsert_fact_row(
                        conn,
                        save_id=save_id,
                        player_uuid=player_uuid,
                        fact_key="nearby:summary",
                        fact_id="ev-nearby-summary",
                        category="nearby",
                        summary=nb_summary,
                        provenance="snapshot",
                        verified=True,
                        importance=0.8 if nb.hostiles_nearby else 0.55,
                        observed_at_ms=ts,
                        metadata={
                            "hostiles_nearby": nb.hostiles_nearby,
                            "nearby_blocks_of_interest": list(nb.nearby_blocks_of_interest[:32]),
                            "nearby_entities": list(nb.nearby_entities[:32]),
                        },
                    )
                    evidence.append(
                        EvidenceRef(
                            evidence_id="ev-nearby-summary",
                            source=EvidenceSource.SNAPSHOT,
                            fact=nb_summary,
                            freshness_ms=0,
                            verified=True,
                        )
                    )

                # 5) Observed containers (strictly distinct from carried inventory).
                for container in snapshot.observed_containers:
                    safe_label = sanitize_untrusted_text(container.label or container.container_id, max_len=80)
                    label_text = container.container_id if safe_label.had_injection else (safe_label.text or container.container_id)
                    c_totals: dict[str, int] = {}
                    for stack in container.items:
                        if stack.count > 0:
                            c_totals[stack.item_id] = c_totals.get(stack.item_id, 0) + stack.count

                    current_c_keys: set[str] = set()
                    for item_id, count in c_totals.items():
                        fact_key = f"container:{container.container_id}:{item_id}"
                        current_c_keys.add(fact_key)
                        fact_id = make_evidence_id("cnt", f"{container.container_id}_{item_id}")
                        summary = (
                            f"observed_container({label_text}): {item_id} x{count} "
                            f"(previously observed, not carried)"
                        )
                        self._upsert_fact_row(
                            conn,
                            save_id=save_id,
                            player_uuid=player_uuid,
                            fact_key=fact_key,
                            fact_id=fact_id,
                            category="observed_container",
                            summary=summary,
                            provenance="observed_container",
                            verified=True,
                            importance=0.55,
                            observed_at_ms=container.observed_at_ms,
                            metadata={
                                "container_id": container.container_id,
                                "label": label_text,
                                "dimension": container.dimension,
                                "item_id": item_id,
                                "count": count,
                                "provenance": "observed_container",
                            },
                        )
                        evidence.append(
                            EvidenceRef(
                                evidence_id=fact_id,
                                source=EvidenceSource.SNAPSHOT,
                                fact=summary,
                                freshness_ms=max(0, ts - container.observed_at_ms),
                                verified=True,
                            )
                        )

                    # Reconcile removed items inside this re-observed container only.
                    prefix = f"container:{container.container_id}:"
                    old_rows = conn.execute(
                        """
                        SELECT fact_key FROM facts
                        WHERE save_id = ? AND player_uuid = ? AND category = 'observed_container'
                          AND active = 1 AND fact_key LIKE ?
                        """,
                        (save_id, player_uuid, prefix + "%"),
                    ).fetchall()
                    for row in old_rows:
                        if row["fact_key"] not in current_c_keys:
                            conn.execute(
                                """
                                UPDATE facts
                                SET active = 0, invalidated_reason = 'removed_from_reobserved_container', updated_at_ms = ?
                                WHERE save_id = ? AND player_uuid = ? AND fact_key = ?
                                """,
                                (ts, save_id, player_uuid, row["fact_key"]),
                            )

                # 6) Observed villager trades.
                for trade in snapshot.observed_trades:
                    safe_loc = sanitize_untrusted_text(trade.location_label, max_len=80)
                    loc_text = "" if safe_loc.had_injection else safe_loc.text
                    safe_prof = sanitize_untrusted_text(trade.villager_profession, max_len=64).text
                    inputs_desc = " + ".join(f"{inp.item_id} x{inp.count}" for inp in trade.inputs)
                    out_desc = f"{trade.output.item_id} x{trade.output.count}"
                    loc_part = f" at {loc_text}" if loc_text else ""
                    summary = (
                        f"observed_trade({safe_prof}{loc_part}): {inputs_desc} -> {out_desc} "
                        f"(uses {trade.uses}/{trade.max_uses})"
                    )
                    fact_key = f"trade:{trade.trade_id}"
                    fact_id = make_evidence_id("trd", trade.trade_id)
                    self._upsert_fact_row(
                        conn,
                        save_id=save_id,
                        player_uuid=player_uuid,
                        fact_key=fact_key,
                        fact_id=fact_id,
                        category="observed_trade",
                        summary=summary,
                        provenance="observed_trade",
                        verified=True,
                        importance=0.8,
                        observed_at_ms=trade.observed_at_ms,
                        metadata={
                            "trade_id": trade.trade_id,
                            "villager_profession": safe_prof,
                            "location_label": loc_text,
                            "inputs": [{"item_id": i.item_id, "count": i.count} for i in trade.inputs],
                            "output": {
                                "item_id": trade.output.item_id,
                                "count": trade.output.count,
                                "enchantments": list(trade.output.enchantments[:8]),
                            },
                            "uses": trade.uses,
                            "max_uses": trade.max_uses,
                            "provenance": "observed_trade",
                        },
                    )
                    evidence.append(
                        EvidenceRef(
                            evidence_id=fact_id,
                            source=EvidenceSource.SNAPSHOT,
                            fact=summary,
                            freshness_ms=max(0, ts - trade.observed_at_ms),
                            verified=True,
                        )
                    )

                # 7) Available local recipes (live overrides take precedence).
                for recipe in snapshot.available_local_recipes:
                    ev_ref = self._upsert_recipe_row(conn, save_id, player_uuid, recipe, ts)
                    if ev_ref is not None:
                        evidence.append(ev_ref)

                # 8) Targeted block/entity.
                if snapshot.target.kind != "none" and snapshot.target.id:
                    safe_tname = sanitize_item_label(snapshot.target.id, snapshot.target.display_name)
                    t_summary = f"target {snapshot.target.kind}: {snapshot.target.id} ({safe_tname})"
                    self._upsert_fact_row(
                        conn,
                        save_id=save_id,
                        player_uuid=player_uuid,
                        fact_key="target:current",
                        fact_id="ev-target-current",
                        category="target",
                        summary=t_summary,
                        provenance="snapshot",
                        verified=True,
                        importance=0.7,
                        observed_at_ms=ts,
                        metadata={
                            "kind": snapshot.target.kind,
                            "id": snapshot.target.id,
                            "display_name": safe_tname,
                        },
                    )
                    evidence.append(
                        EvidenceRef(
                            evidence_id="ev-target-current",
                            source=EvidenceSource.SNAPSHOT,
                            fact=t_summary,
                            freshness_ms=0,
                            verified=True,
                        )
                    )
                else:
                    conn.execute(
                        """
                        UPDATE facts
                        SET active = 0, invalidated_reason = 'no_current_target', updated_at_ms = ?
                        WHERE save_id = ? AND player_uuid = ? AND fact_key = 'target:current' AND active = 1
                        """,
                        (ts, save_id, player_uuid),
                    )

        return evidence

    def upsert_recipe_fact(
        self,
        save_id: str,
        player_uuid: str,
        recipe: RecipeSnapshot,
        observed_at_ms: int | None = None,
    ) -> EvidenceRef | None:
        ts = observed_at_ms if observed_at_ms is not None else now_ms()
        with self._lock:
            conn = self._require_conn()
            with conn:
                return self._upsert_recipe_row(conn, save_id, player_uuid, recipe, ts)

    def _upsert_recipe_row(
        self,
        conn: sqlite3.Connection,
        save_id: str,
        player_uuid: str,
        recipe: RecipeSnapshot,
        observed_at_ms: int,
    ) -> EvidenceRef | None:
        fact_key = f"recipe:{recipe.output_item_id}"
        fact_id = make_evidence_id("rec", recipe.output_item_id)
        incoming_priority = _RECIPE_SOURCE_PRIORITY.get(recipe.source, 1) + (1 if recipe.overrides_vanilla else 0)

        existing = conn.execute(
            """
            SELECT metadata_json, observed_at_ms
            FROM facts
            WHERE save_id = ? AND player_uuid = ? AND fact_key = ? AND active = 1
            """,
            (save_id, player_uuid, fact_key),
        ).fetchone()
        if existing is not None:
            old_meta = json.loads(existing["metadata_json"] or "{}")
            old_priority = _RECIPE_SOURCE_PRIORITY.get(str(old_meta.get("source", "mc_fallback")), 1) + (
                1 if old_meta.get("overrides_vanilla") else 0
            )
            # Never let a lower-priority source overwrite a live datapack/mcinsight override.
            if incoming_priority < old_priority:
                return None

        ing_desc = " + ".join(
            f"{ing.item_id} x{ing.count}" + (f" ({ing.tag})" if ing.tag else "")
            for ing in recipe.ingredients
        )
        override_tag = " [datapack_override]" if recipe.overrides_vanilla else ""
        summary = f"recipe {recipe.output_item_id} x{recipe.output_count} requires {ing_desc}{override_tag}"
        ev_source = (
            EvidenceSource.MCINSIGHT
            if recipe.source in ("mcinsight", "datapack_override")
            else EvidenceSource.MC_FALLBACK
        )
        self._upsert_fact_row(
            conn,
            save_id=save_id,
            player_uuid=player_uuid,
            fact_key=fact_key,
            fact_id=fact_id,
            category="recipe",
            summary=summary,
            provenance=recipe.source,
            verified=True,
            importance=0.75 if recipe.overrides_vanilla else 0.65,
            observed_at_ms=observed_at_ms,
            metadata={
                "recipe_id": recipe.recipe_id,
                "recipe_type": recipe.recipe_type,
                "output_item_id": recipe.output_item_id,
                "output_count": recipe.output_count,
                "ingredients": [
                    {"item_id": ing.item_id, "count": ing.count, "tag": ing.tag}
                    for ing in recipe.ingredients
                ],
                "source": recipe.source,
                "overrides_vanilla": recipe.overrides_vanilla,
            },
        )
        return EvidenceRef(
            evidence_id=fact_id,
            source=ev_source,
            fact=summary,
            freshness_ms=0,
            verified=True,
        )

    def _upsert_fact_row(
        self,
        conn: sqlite3.Connection,
        *,
        save_id: str,
        player_uuid: str,
        fact_key: str,
        fact_id: str,
        category: str,
        summary: str,
        provenance: str,
        verified: bool,
        importance: float,
        observed_at_ms: int,
        metadata: dict[str, Any],
    ) -> None:
        conn.execute(
            """
            INSERT INTO facts (
                save_id, player_uuid, fact_key, fact_id, category, summary,
                provenance, verified, active, invalidated_reason, importance,
                observed_at_ms, updated_at_ms, metadata_json
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, NULL, ?, ?, ?, ?)
            ON CONFLICT(save_id, player_uuid, fact_key) DO UPDATE SET
                fact_id = excluded.fact_id,
                category = excluded.category,
                summary = excluded.summary,
                provenance = excluded.provenance,
                verified = excluded.verified,
                active = 1,
                invalidated_reason = NULL,
                importance = excluded.importance,
                observed_at_ms = excluded.observed_at_ms,
                updated_at_ms = excluded.updated_at_ms,
                metadata_json = excluded.metadata_json
            """,
            (
                save_id,
                player_uuid,
                fact_key,
                fact_id,
                category,
                summary,
                provenance,
                1 if verified else 0,
                importance,
                observed_at_ms,
                observed_at_ms,
                json.dumps(metadata, ensure_ascii=False),
            ),
        )

    # ------------------------------------------------------------------
    # Bounded scored retrieval
    # ------------------------------------------------------------------

    def retrieve_context(
        self,
        save_id: str,
        player_uuid: str,
        query: str,
        *,
        snapshot: WorldSnapshot | None = None,
        limit: int = 12,
    ) -> RetrievedMemory:
        bounded_limit = max(1, min(limit, 50))
        query_parts = [query]
        reference_ms = now_ms()
        if snapshot is not None:
            reference_ms = max(reference_ms, snapshot.captured_at_ms)
            query_parts.append(snapshot.dimension)
            query_parts.append(snapshot.biome)
            if snapshot.equipment.main_hand:
                query_parts.append(snapshot.equipment.main_hand.item_id)
            if snapshot.target.kind != "none" and snapshot.target.id:
                query_parts.append(snapshot.target.id)
            for item in snapshot.inventory[:16]:
                query_parts.append(item.item_id)
        query_tokens = _tokenize_for_retrieval(" ".join(query_parts))

        with self._lock:
            conn = self._require_conn()

            # 1) Episodes
            ep_rows = conn.execute(
                """
                SELECT episode_id, event_type, dedup_key, summary, provenance, dimension,
                       pos_x, pos_y, pos_z, importance, occurrence_count, last_seen_ms, metadata_json
                FROM episodes
                WHERE save_id = ? AND player_uuid = ?
                ORDER BY last_seen_ms DESC
                LIMIT 120
                """,
                (save_id, player_uuid),
            ).fetchall()
            scored_eps: list[tuple[float, MemoryRecord]] = []
            for row in ep_rows:
                meta = json.loads(row["metadata_json"] or "{}")
                meta["event_type"] = row["event_type"]
                meta["dedup_key"] = row["dedup_key"]
                meta["dimension"] = row["dimension"]
                meta["occurrence_count"] = int(row["occurrence_count"])
                if row["pos_x"] is not None:
                    meta["position"] = {"x": row["pos_x"], "y": row["pos_y"], "z": row["pos_z"]}
                rec = MemoryRecord(
                    record_id=str(row["episode_id"]),
                    kind="episode",
                    summary=str(row["summary"]),
                    provenance=str(row["provenance"]),
                    timestamp_ms=int(row["last_seen_ms"]),
                    importance=float(row["importance"]),
                    status=str(row["event_type"]),
                    metadata=meta,
                )
                score = _score_record(
                    query_tokens,
                    f"{rec.summary} {row['event_type']} {row['dedup_key']}",
                    rec.timestamp_ms,
                    rec.importance,
                    reference_ms,
                )
                scored_eps.append((score, rec))
            scored_eps.sort(key=lambda pair: (pair[0], pair[1].timestamp_ms), reverse=True)
            episodes = [rec for _, rec in scored_eps[:bounded_limit]]

            # 2) Active facts only (stale/invalidated facts are excluded).
            fact_rows = conn.execute(
                """
                SELECT fact_id, fact_key, category, summary, provenance, verified,
                       importance, observed_at_ms, metadata_json
                FROM facts
                WHERE save_id = ? AND player_uuid = ? AND active = 1
                ORDER BY updated_at_ms DESC
                LIMIT 150
                """,
                (save_id, player_uuid),
            ).fetchall()
            scored_durable: list[tuple[float, MemoryRecord]] = []
            scored_snapshot: list[tuple[float, MemoryRecord]] = []
            for row in fact_rows:
                meta = json.loads(row["metadata_json"] or "{}")
                meta["fact_key"] = row["fact_key"]
                meta["category"] = row["category"]
                meta["verified"] = bool(row["verified"])
                rec = MemoryRecord(
                    record_id=str(row["fact_id"]),
                    kind="fact",
                    summary=str(row["summary"]),
                    provenance=str(row["provenance"]),
                    timestamp_ms=int(row["observed_at_ms"]),
                    importance=float(row["importance"]),
                    status=str(row["category"]),
                    metadata=meta,
                )
                score = _score_record(
                    query_tokens,
                    f"{rec.summary} {row['fact_key']} {row['category']}",
                    rec.timestamp_ms,
                    rec.importance,
                    reference_ms,
                )
                if rec.status in _HISTORICAL_FACT_CATEGORIES:
                    scored_durable.append((score, rec))
                else:
                    scored_snapshot.append((score, rec))
            scored_durable.sort(key=lambda pair: (pair[0], pair[1].timestamp_ms), reverse=True)
            scored_snapshot.sort(key=lambda pair: (pair[0], pair[1].timestamp_ms), reverse=True)
            # Reserve capacity for historical/cross-turn facts so large carried inventories never crowd them out.
            chosen_pairs = list(scored_durable[:bounded_limit])
            if len(chosen_pairs) < bounded_limit:
                chosen_pairs.extend(scored_snapshot[: bounded_limit - len(chosen_pairs)])
            chosen_pairs.sort(key=lambda pair: (pair[0], pair[1].timestamp_ms), reverse=True)
            facts = [rec for _, rec in chosen_pairs]

            # 3) Active preferences
            pref_rows = conn.execute(
                """
                SELECT pref_id, pref_key, pref_value, provenance, updated_at_ms, metadata_json
                FROM preferences
                WHERE save_id = ? AND player_uuid = ? AND active = 1
                ORDER BY updated_at_ms DESC
                LIMIT ?
                """,
                (save_id, player_uuid, bounded_limit),
            ).fetchall()
            preferences = [
                MemoryRecord(
                    record_id=str(row["pref_id"]),
                    kind="preference",
                    summary=f"{row['pref_key']}={row['pref_value']}",
                    provenance=str(row["provenance"]),
                    timestamp_ms=int(row["updated_at_ms"]),
                    importance=0.85,
                    status="active",
                    metadata={
                        "key": row["pref_key"],
                        "value": row["pref_value"],
                        **json.loads(row["metadata_json"] or "{}"),
                    },
                )
                for row in pref_rows
            ]

            # 4) Goals (prioritize accepted, proposed, paused, and recent rejected so rejections aren't repeated).
            goal_rows = conn.execute(
                """
                SELECT goal_id, title, status, reason, constraints_json, evidence_ids_json,
                       updated_at_ms, metadata_json
                FROM goals
                WHERE save_id = ? AND player_uuid = ?
                ORDER BY updated_at_ms DESC
                LIMIT 60
                """,
                (save_id, player_uuid),
            ).fetchall()
            goal_status_weight = {
                GoalStatus.ACCEPTED.value: 0.95,
                GoalStatus.PROPOSED.value: 0.80,
                GoalStatus.REJECTED.value: 0.78,
                GoalStatus.PAUSED.value: 0.65,
                GoalStatus.COMPLETED.value: 0.30,
            }
            scored_goals: list[tuple[float, MemoryRecord]] = []
            for row in goal_rows:
                st = str(row["status"])
                meta = json.loads(row["metadata_json"] or "{}")
                meta["constraints"] = json.loads(row["constraints_json"] or "[]")
                meta["evidence_ids"] = json.loads(row["evidence_ids_json"] or "[]")
                meta["reason"] = str(row["reason"])
                rec = MemoryRecord(
                    record_id=str(row["goal_id"]),
                    kind="goal",
                    summary=str(row["title"]),
                    provenance="planner",
                    timestamp_ms=int(row["updated_at_ms"]),
                    importance=goal_status_weight.get(st, 0.5),
                    status=st,
                    metadata=meta,
                )
                score = _score_record(
                    query_tokens,
                    f"{rec.summary} {row['reason']} {' '.join(meta['constraints'])}",
                    rec.timestamp_ms,
                    rec.importance,
                    reference_ms,
                )
                scored_goals.append((score, rec))
            scored_goals.sort(key=lambda pair: (pair[0], pair[1].timestamp_ms), reverse=True)
            goals = [rec for _, rec in scored_goals[:bounded_limit]]

            # 5) Recent recommendations
            rec_limit = min(bounded_limit, 5)
            rec_rows = conn.execute(
                """
                SELECT rec_id, request_id, summary, evidence_ids_json, missing_facts_json,
                       reconsider_when_json, created_at_ms
                FROM recommendations
                WHERE save_id = ? AND player_uuid = ?
                ORDER BY created_at_ms DESC
                LIMIT ?
                """,
                (save_id, player_uuid, rec_limit),
            ).fetchall()
            recommendations = [
                MemoryRecord(
                    record_id=str(row["rec_id"]),
                    kind="recommendation",
                    summary=str(row["summary"]),
                    provenance="planner",
                    timestamp_ms=int(row["created_at_ms"]),
                    importance=0.6,
                    status=str(row["request_id"]),
                    metadata={
                        "request_id": row["request_id"],
                        "evidence_ids": json.loads(row["evidence_ids_json"] or "[]"),
                        "missing_facts": json.loads(row["missing_facts_json"] or "[]"),
                        "reconsider_when": json.loads(row["reconsider_when_json"] or "[]"),
                    },
                )
                for row in rec_rows
            ]

        return RetrievedMemory(
            episodes=episodes,
            facts=facts,
            preferences=preferences,
            goals=goals,
            recent_recommendations=recommendations,
        )

    # ------------------------------------------------------------------
    # Goals, Preferences, Recommendations
    # ------------------------------------------------------------------

    def upsert_goal(
        self,
        save_id: str,
        player_uuid: str,
        title: str,
        status: GoalStatus,
        reason: str,
        *,
        goal_id: str | None = None,
        constraints: list[str] | None = None,
        evidence_ids: list[str] | None = None,
    ) -> str:
        if detect_injection_attempt(title):
            raise ValueError("Refused to persist goal title containing untrusted directive/injection")
        if detect_injection_attempt(reason):
            raise ValueError("Refused to persist goal reason containing untrusted directive/injection")
        for c in constraints or []:
            if c and detect_injection_attempt(c):
                raise ValueError("Refused to persist goal constraint containing untrusted directive/injection")
        safe_title = sanitize_untrusted_text(title, max_len=200).text
        if not safe_title:
            raise ValueError("Goal title cannot be empty")
        safe_reason = strip_private_reasoning(sanitize_untrusted_text(reason, max_len=400).text)
        safe_constraints = [
            sanitize_untrusted_text(c, max_len=120).text
            for c in (constraints or [])
            if c and not detect_injection_attempt(c)
        ]
        safe_ev_ids = [
            sanitize_untrusted_text(e, max_len=128).text
            for e in (evidence_ids or [])
            if e and not detect_injection_attempt(e)
        ]

        gid = goal_id or f"goal-{new_id()[:12]}"
        ts = now_ms()
        with self._lock:
            conn = self._require_conn()
            with conn:
                conn.execute(
                    """
                    INSERT INTO goals (
                        save_id, player_uuid, goal_id, title, status, reason,
                        constraints_json, evidence_ids_json, created_at_ms, updated_at_ms, metadata_json
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, '{}')
                    ON CONFLICT(save_id, player_uuid, goal_id) DO UPDATE SET
                        title = excluded.title,
                        status = excluded.status,
                        reason = excluded.reason,
                        constraints_json = excluded.constraints_json,
                        evidence_ids_json = excluded.evidence_ids_json,
                        updated_at_ms = excluded.updated_at_ms
                    """,
                    (
                        save_id,
                        player_uuid,
                        gid,
                        safe_title,
                        status.value,
                        safe_reason,
                        json.dumps(safe_constraints, ensure_ascii=False),
                        json.dumps(safe_ev_ids, ensure_ascii=False),
                        ts,
                        ts,
                    ),
                )
        return gid

    def record_preference(
        self,
        save_id: str,
        player_uuid: str,
        key: str,
        value: str,
        provenance: str = "player_input",
    ) -> str:
        if provenance not in ("player_input", "planner", "system_setting"):
            raise ValueError(f"Untrusted provenance cannot write durable preferences: {provenance!r}")
        if detect_injection_attempt(key) or detect_injection_attempt(value):
            raise ValueError("Refused to write injection-tainted text to durable preferences")
        safe_key = sanitize_untrusted_text(key, max_len=120).text
        safe_val = sanitize_untrusted_text(value, max_len=240).text
        if not safe_key or not safe_val:
            raise ValueError("Preference key and value must be non-empty")

        pref_id = make_evidence_id("pref", safe_key)
        ts = now_ms()
        with self._lock:
            conn = self._require_conn()
            with conn:
                conn.execute(
                    """
                    INSERT INTO preferences (
                        save_id, player_uuid, pref_key, pref_id, pref_value,
                        provenance, active, created_at_ms, updated_at_ms, metadata_json
                    ) VALUES (?, ?, ?, ?, ?, ?, 1, ?, ?, '{}')
                    ON CONFLICT(save_id, player_uuid, pref_key) DO UPDATE SET
                        pref_value = excluded.pref_value,
                        provenance = excluded.provenance,
                        active = 1,
                        updated_at_ms = excluded.updated_at_ms
                    """,
                    (save_id, player_uuid, safe_key, pref_id, safe_val, provenance, ts, ts),
                )
        return pref_id

    def deactivate_preference(self, save_id: str, player_uuid: str, key: str) -> None:
        with self._lock:
            conn = self._require_conn()
            with conn:
                conn.execute(
                    """
                    UPDATE preferences
                    SET active = 0, updated_at_ms = ?
                    WHERE save_id = ? AND player_uuid = ? AND pref_key = ?
                    """,
                    (now_ms(), save_id, player_uuid, key),
                )

    def record_recommendation(
        self,
        save_id: str,
        player_uuid: str,
        request_id: str,
        summary: str,
        evidence_ids: list[str],
        missing_facts: list[str],
        reconsider_when: list[str],
    ) -> str:
        clean_summary = strip_private_reasoning(sanitize_untrusted_text(summary, max_len=320).text)
        clean_ev = [e for e in evidence_ids[:32] if e and not detect_injection_attempt(e)]
        clean_missing = [
            sanitize_untrusted_text(m, max_len=180).text
            for m in missing_facts[:16]
            if m and not detect_injection_attempt(m)
        ]
        clean_reconsider = [
            sanitize_untrusted_text(r, max_len=180).text
            for r in reconsider_when[:16]
            if r and not detect_injection_attempt(r)
        ]
        rec_id = f"rec-{new_id()[:12]}"
        ts = now_ms()
        with self._lock:
            conn = self._require_conn()
            with conn:
                conn.execute(
                    """
                    INSERT INTO recommendations (
                        rec_id, save_id, player_uuid, request_id, summary,
                        evidence_ids_json, missing_facts_json, reconsider_when_json, created_at_ms
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        rec_id,
                        save_id,
                        player_uuid,
                        request_id,
                        clean_summary,
                        json.dumps(clean_ev, ensure_ascii=False),
                        json.dumps(clean_missing, ensure_ascii=False),
                        json.dumps(clean_reconsider, ensure_ascii=False),
                        ts,
                    ),
                )
        return rec_id

    # ------------------------------------------------------------------
    # Player settings: silent mode & initiative tracking
    # ------------------------------------------------------------------

    def get_silent_mode(self, save_id: str, player_uuid: str) -> bool:
        with self._lock:
            conn = self._require_conn()
            row = conn.execute(
                """
                SELECT silent_mode FROM player_settings
                WHERE save_id = ? AND player_uuid = ?
                """,
                (save_id, player_uuid),
            ).fetchone()
            return bool(row["silent_mode"]) if row is not None else False

    def set_silent_mode(self, save_id: str, player_uuid: str, silent: bool) -> None:
        ts = now_ms()
        with self._lock:
            conn = self._require_conn()
            with conn:
                conn.execute(
                    """
                    INSERT INTO player_settings (
                        save_id, player_uuid, silent_mode, updated_at_ms
                    ) VALUES (?, ?, ?, ?)
                    ON CONFLICT(save_id, player_uuid) DO UPDATE SET
                        silent_mode = excluded.silent_mode,
                        updated_at_ms = excluded.updated_at_ms
                    """,
                    (save_id, player_uuid, 1 if silent else 0, ts),
                )

    def get_initiative_state(
        self,
        save_id: str,
        player_uuid: str,
        session_id: str,
    ) -> dict[str, Any]:
        with self._lock:
            conn = self._require_conn()
            row = conn.execute(
                """
                SELECT silent_mode, last_initiative_ms, last_session_id,
                       session_initiative_calls, initiative_seen_keys_json
                FROM player_settings
                WHERE save_id = ? AND player_uuid = ?
                """,
                (save_id, player_uuid),
            ).fetchone()
            if row is None:
                return {
                    "silent_mode": False,
                    "last_initiative_ms": 0,
                    "session_calls": 0,
                    "seen_keys": [],
                }
            calls = (
                int(row["session_initiative_calls"])
                if str(row["last_session_id"]) == session_id
                else 0
            )
            return {
                "silent_mode": bool(row["silent_mode"]),
                "last_initiative_ms": int(row["last_initiative_ms"]),
                "session_calls": calls,
                "seen_keys": json.loads(row["initiative_seen_keys_json"] or "[]"),
            }

    def record_initiative_spoken(
        self,
        save_id: str,
        player_uuid: str,
        session_id: str,
        timestamp_ms: int,
        trigger_key: str,
    ) -> None:
        with self._lock:
            conn = self._require_conn()
            state = self.get_initiative_state(save_id, player_uuid, session_id)
            seen = list(state["seen_keys"])
            if trigger_key not in seen:
                seen.append(trigger_key)
            seen = seen[-128:]
            new_calls = int(state["session_calls"]) + 1
            with conn:
                conn.execute(
                    """
                    INSERT INTO player_settings (
                        save_id, player_uuid, silent_mode, last_initiative_ms,
                        last_session_id, session_initiative_calls,
                        initiative_seen_keys_json, updated_at_ms
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(save_id, player_uuid) DO UPDATE SET
                        last_initiative_ms = excluded.last_initiative_ms,
                        last_session_id = excluded.last_session_id,
                        session_initiative_calls = excluded.session_initiative_calls,
                        initiative_seen_keys_json = excluded.initiative_seen_keys_json,
                        updated_at_ms = excluded.updated_at_ms
                    """,
                    (
                        save_id,
                        player_uuid,
                        1 if state["silent_mode"] else 0,
                        timestamp_ms,
                        session_id,
                        new_calls,
                        json.dumps(seen, ensure_ascii=False),
                        now_ms(),
                    ),
                )

    # ------------------------------------------------------------------
    # Typed inspection helpers for Planner / Initiative
    # ------------------------------------------------------------------

    def get_active_facts(
        self,
        save_id: str,
        player_uuid: str,
        *,
        categories: set[str] | None = None,
    ) -> list[MemoryRecord]:
        with self._lock:
            conn = self._require_conn()
            rows = conn.execute(
                """
                SELECT fact_id, fact_key, category, summary, provenance, verified,
                       importance, observed_at_ms, metadata_json
                FROM facts
                WHERE save_id = ? AND player_uuid = ? AND active = 1
                ORDER BY updated_at_ms DESC
                """,
                (save_id, player_uuid),
            ).fetchall()
            records: list[MemoryRecord] = []
            for row in rows:
                cat = str(row["category"])
                if categories is not None and cat not in categories:
                    continue
                meta = json.loads(row["metadata_json"] or "{}")
                meta["fact_key"] = row["fact_key"]
                meta["category"] = cat
                meta["verified"] = bool(row["verified"])
                records.append(
                    MemoryRecord(
                        record_id=str(row["fact_id"]),
                        kind="fact",
                        summary=str(row["summary"]),
                        provenance=str(row["provenance"]),
                        timestamp_ms=int(row["observed_at_ms"]),
                        importance=float(row["importance"]),
                        status=cat,
                        metadata=meta,
                    )
                )
            return records

    def get_goals(
        self,
        save_id: str,
        player_uuid: str,
        *,
        statuses: set[str] | None = None,
    ) -> list[MemoryRecord]:
        with self._lock:
            conn = self._require_conn()
            rows = conn.execute(
                """
                SELECT goal_id, title, status, reason, constraints_json, evidence_ids_json,
                       updated_at_ms, metadata_json
                FROM goals
                WHERE save_id = ? AND player_uuid = ?
                ORDER BY updated_at_ms DESC
                """,
                (save_id, player_uuid),
            ).fetchall()
            records: list[MemoryRecord] = []
            for row in rows:
                st = str(row["status"])
                if statuses is not None and st not in statuses:
                    continue
                meta = json.loads(row["metadata_json"] or "{}")
                meta["constraints"] = json.loads(row["constraints_json"] or "[]")
                meta["evidence_ids"] = json.loads(row["evidence_ids_json"] or "[]")
                meta["reason"] = str(row["reason"])
                records.append(
                    MemoryRecord(
                        record_id=str(row["goal_id"]),
                        kind="goal",
                        summary=str(row["title"]),
                        provenance="planner",
                        timestamp_ms=int(row["updated_at_ms"]),
                        importance=0.9 if st == GoalStatus.ACCEPTED.value else 0.7,
                        status=st,
                        metadata=meta,
                    )
                )
            return records

    # ------------------------------------------------------------------
    # World Export & Scoped Reset
    # ------------------------------------------------------------------

    def export_world(self, save_id: str, player_uuid: str) -> dict[str, Any]:
        with self._lock:
            conn = self._require_conn()

            def dump(query: str, params: tuple[Any, ...]) -> list[dict[str, Any]]:
                return [dict(row) for row in conn.execute(query, params).fetchall()]

            settings_rows = dump(
                "SELECT * FROM player_settings WHERE save_id = ? AND player_uuid = ?",
                (save_id, player_uuid),
            )
            return {
                "schema_version": SCHEMA_VERSION,
                "save_id": save_id,
                "player_uuid": player_uuid,
                "exported_at_ms": now_ms(),
                "migrations": self.applied_migrations(),
                "episodes": dump(
                    "SELECT * FROM episodes WHERE save_id = ? AND player_uuid = ? ORDER BY last_seen_ms DESC",
                    (save_id, player_uuid),
                ),
                "facts": dump(
                    "SELECT * FROM facts WHERE save_id = ? AND player_uuid = ? ORDER BY updated_at_ms DESC",
                    (save_id, player_uuid),
                ),
                "preferences": dump(
                    "SELECT * FROM preferences WHERE save_id = ? AND player_uuid = ? ORDER BY updated_at_ms DESC",
                    (save_id, player_uuid),
                ),
                "goals": dump(
                    "SELECT * FROM goals WHERE save_id = ? AND player_uuid = ? ORDER BY updated_at_ms DESC",
                    (save_id, player_uuid),
                ),
                "recommendations": dump(
                    "SELECT * FROM recommendations WHERE save_id = ? AND player_uuid = ? ORDER BY created_at_ms DESC",
                    (save_id, player_uuid),
                ),
                "settings": settings_rows[0] if settings_rows else {"silent_mode": 0},
            }

    def reset_world(
        self,
        save_id: str,
        player_uuid: str,
        *,
        confirm: bool,
        confirm_save_id: str,
    ) -> dict[str, int]:
        if not confirm or confirm_save_id != save_id:
            raise ValueError(
                "Scoped world reset requires confirm=True and confirm_save_id matching save_id"
            )
        tables = (
            "episodes",
            "facts",
            "preferences",
            "goals",
            "recommendations",
            "event_dedup",
            "player_settings",
        )
        deleted: dict[str, int] = {}
        with self._lock:
            conn = self._require_conn()
            with conn:
                for table in tables:
                    cur = conn.execute(
                        f"DELETE FROM {table} WHERE save_id = ? AND player_uuid = ?",
                        (save_id, player_uuid),
                    )
                    deleted[table] = int(cur.rowcount)
        return deleted


# Verify structural compliance at import-test time without adding overhead.
assert issubclass(SQLiteMemoryStore, MemoryStorePort)
