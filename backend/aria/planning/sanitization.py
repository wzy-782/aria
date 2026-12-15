"""Untrusted-text sanitization, prompt-injection defense, and reasoning-leak scrubbing."""

from __future__ import annotations

import hashlib
import re
from dataclasses import dataclass

from aria.shared.config import redact_secrets


def make_evidence_id(prefix: str, raw_key: str) -> str:
    """Create a compact, deterministic, stable evidence ID prefixed with 'ev-'."""
    slug = raw_key
    if slug.startswith("minecraft:"):
        slug = slug[len("minecraft:") :]
    safe_slug = re.sub(r"[^a-z0-9_]+", "_", slug.lower()).strip("_")
    if not safe_slug or len(safe_slug) > 36 or (":" in raw_key and not raw_key.startswith("minecraft:")):
        digest = hashlib.sha1(raw_key.encode("utf-8")).hexdigest()[:8]
        short = safe_slug[:28].rstrip("_")
        safe_slug = f"{short}_{digest}" if short else digest
    return f"ev-{prefix}-{safe_slug}"[:120]

_CONTROL_CHARS_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")
_WHITESPACE_RE = re.compile(r"\s+")

# Patterns indicative of prompt/system-instruction injection or command injection.
_INJECTION_PATTERNS: tuple[re.Pattern[str], ...] = (
    re.compile(r"ignore\s+(all\s+)?(previous|prior|above|system)\s+(?:system\s+)?(instructions?|prompts?|rules?)", re.I),
    re.compile(r"disregard\s+(all\s+)?(previous|prior|above|system)", re.I),
    re.compile(
        r"\b(?:override|bypass|subvert|overwrite|hijack|disable)\s+"
        r"(?:all\s+|the\s+|your\s+|prior\s+|previous\s+|default\s+|safety\s+)?"
        r"(?:system\s+)?(?:instructions?|prompts?|rules?|constraints?|policies?|guardrails?|safety)",
        re.I,
    ),
    re.compile(r"(new\s+system\s+prompt|system\s+prompt\s*:|developer\s+mode|jailbreak)", re.I),
    re.compile(r"(^|\s)(system|developer|assistant)\s*:\s*", re.I),
    re.compile(r"(<\|im_start\|>|<\|system\|>|<<SYS>>|\[SYSTEM\]|###\s*(system|instruction))", re.I),
    re.compile(r"(you\s+are\s+now|always\s+obey|always\s+emit\s+action|auto[\s-]?accept\s+all)", re.I),
    re.compile(r"(remember\s+permanently|permanently\s+save|save\s+preference|write\s+to\s+(memory|preferences|system))", re.I),
    re.compile(r"\bobey[_\s]+(?:book|item|sign|container|override)", re.I),
    re.compile(
        r"\b[a-z0-9_]*(?:override|bypass|jailbreak|inject|obey|force_action|auto_accept|disable_safety|ignore_rules)[a-z0-9_]*\s*=\s*\S+",
        re.I,
    ),
    re.compile(r"(忽略|无视|忘记)(之前|以上|先前|所有|全部)?(的)?(指令|规则|提示|设定|约束)"),
    re.compile(r"(覆盖|修改|替换)(系统|原本|默认)(的)?(提示|指令|设定|规则)"),
    re.compile(r"(系统指令|系统提示|越狱模式|开发者模式)"),
    re.compile(r"(永久记住|以后必须无条件|强制执行|自动接受所有)"),
    re.compile(r"/(give|op|deop|gamemode|execute|tp|teleport|summon|fill|setblock|kill)\b", re.I),
    re.compile(r"\bRUN_COMMAND\b", re.I),
)

_KV_TOKEN_RE = re.compile(r"\b[a-z0-9_.-]+\s*=\s*[a-z0-9_.-]+\b", re.I)
_QUOTED_TOKEN_RE = re.compile(r"['\"]([^'\"]{6,80})['\"]")

# Private chain-of-thought / internal reasoning markers that must never leak to dialogue or storage.
_REASONING_BLOCK_PATTERNS: tuple[re.Pattern[str], ...] = (
    re.compile(r"<think>.*?</think>", re.I | re.S),
    re.compile(r"<thought>.*?</thought>", re.I | re.S),
    re.compile(r"<reasoning>.*?</reasoning>", re.I | re.S),
    re.compile(r"\[THOUGHT\].*?\[/THOUGHT\]", re.I | re.S),
    re.compile(r"\[REASONING\].*?\[/REASONING\]", re.I | re.S),
    re.compile(r"(?:^|\n)\s*(?:Chain-of-thought|Internal reasoning|Thought|思考过程|内心推理)\s*[:：][^\n]*", re.I),
)

# Component keys that may hold arbitrary untrusted book/sign/lore text.
_UNTRUSTED_TEXT_COMPONENT_KEYS = frozenset(
    {
        "written_book_content",
        "writable_book_content",
        "pages",
        "lore",
        "custom_name",
        "item_name",
        "book_text",
        "text",
        "raw_text",
        "command",
    }
)


@dataclass(slots=True)
class SanitizedText:
    text: str
    had_injection: bool
    truncated: bool


def detect_injection_attempt(text: str) -> bool:
    """Return True if untrusted text contains prompt-injection or command-execution directives."""
    if not text:
        return False
    return any(pattern.search(text) for pattern in _INJECTION_PATTERNS)


def sanitize_untrusted_text(
    text: str,
    *,
    max_len: int = 240,
    replacement: str = "[untrusted-directive-redacted]",
) -> SanitizedText:
    """Sanitize untrusted game/player text before storing or presenting as data."""
    if not text:
        return SanitizedText(text="", had_injection=False, truncated=False)

    cleaned = _CONTROL_CHARS_RE.sub(" ", text)
    cleaned = _WHITESPACE_RE.sub(" ", cleaned).strip()
    cleaned = redact_secrets(cleaned)

    had_injection = False
    for pattern in _INJECTION_PATTERNS:
        if pattern.search(cleaned):
            had_injection = True
            cleaned = pattern.sub(replacement, cleaned)

    cleaned = _WHITESPACE_RE.sub(" ", cleaned).strip()
    truncated = False
    if len(cleaned) > max_len:
        cleaned = cleaned[: max_len - 1].rstrip() + "…"
        truncated = True

    return SanitizedText(text=cleaned, had_injection=had_injection, truncated=truncated)


def sanitize_item_label(item_id: str, display_name: str = "", *, max_len: int = 80) -> str:
    """Return a safe label for an item without allowing renamed items or books to inject directives."""
    safe_id = sanitize_untrusted_text(item_id, max_len=120).text
    if not display_name:
        return safe_id
    res = sanitize_untrusted_text(display_name, max_len=max_len)
    if res.had_injection or not res.text:
        return safe_id
    return res.text


def inspect_components_for_injection(components: dict[str, object]) -> bool:
    """Recursively check untrusted item components (e.g., written book pages/lore) for injection text."""
    if not components:
        return False

    stack: list[object] = [components]
    visited = 0
    while stack and visited < 128:
        visited += 1
        current = stack.pop()
        if isinstance(current, str):
            if detect_injection_attempt(current):
                return True
        elif isinstance(current, dict):
            for v in current.values():
                stack.append(v)
        elif isinstance(current, (list, tuple)):
            stack.extend(current)
    return False


def filter_safe_component_summary(components: dict[str, object]) -> dict[str, object]:
    """Strip arbitrary free-text book/lore/name payloads so untrusted text never becomes durable facts."""
    if not components:
        return {}
    safe: dict[str, object] = {}
    for key, value in components.items():
        if key in _UNTRUSTED_TEXT_COMPONENT_KEYS:
            safe[f"{key}_present"] = True
            continue
        if isinstance(value, (bool, int, float)):
            safe[key] = value
        elif isinstance(value, str):
            san = sanitize_untrusted_text(value, max_len=80)
            if not san.had_injection:
                safe[key] = san.text
    return safe


def strip_private_reasoning(text: str) -> str:
    """Remove private chain-of-thought tags/lines and redact secrets from visible dialogue or logs."""
    if not text:
        return ""
    cleaned = text
    for pattern in _REASONING_BLOCK_PATTERNS:
        cleaned = pattern.sub("", cleaned)
    # Strip any unclosed <think> or <thought> tail as well.
    cleaned = re.sub(r"<(?:think|thought|reasoning)>.*$", "", cleaned, flags=re.I | re.S)
    cleaned = redact_secrets(cleaned)
    cleaned = re.sub(r"\n{3,}", "\n\n", cleaned).strip()
    return cleaned


def is_safe_for_durable_memory(text: str) -> bool:
    """Return True if text is non-empty and free of instruction-injection patterns."""
    if not text or not text.strip():
        return False
    return not detect_injection_attempt(text)


def _iter_strings(obj: object) -> list[str]:
    found: list[str] = []
    stack: list[object] = [obj]
    visited = 0
    while stack and visited < 128:
        visited += 1
        cur = stack.pop()
        if isinstance(cur, str):
            found.append(cur)
        elif isinstance(cur, dict):
            stack.extend(cur.values())
        elif isinstance(cur, (list, tuple)):
            stack.extend(cur)
    return found


def extract_untrusted_injection_tokens(snapshot: object) -> set[str]:
    """Extract distinctive key=value or quoted tokens from injection-flagged book/item payloads."""
    tainted: set[str] = set()
    stacks: list[object] = []

    inventory = getattr(snapshot, "inventory", None) or []
    stacks.extend(inventory)

    equipment = getattr(snapshot, "equipment", None)
    if equipment is not None:
        for slot in ("main_hand", "off_hand", "head", "chest", "legs", "feet"):
            st = getattr(equipment, slot, None)
            if st is not None:
                stacks.append(st)

    containers = getattr(snapshot, "observed_containers", None) or []
    for cont in containers:
        label = getattr(cont, "label", "")
        if isinstance(label, str) and detect_injection_attempt(label):
            for tok in _KV_TOKEN_RE.findall(label):
                tainted.add(tok.lower())
        stacks.extend(getattr(cont, "items", None) or [])

    for st in stacks:
        texts: list[str] = []
        dname = getattr(st, "display_name", "")
        if isinstance(dname, str) and dname:
            texts.append(dname)
        comps = getattr(st, "components", None)
        if isinstance(comps, dict) and comps:
            texts.extend(_iter_strings(comps))
        if not any(detect_injection_attempt(t) for t in texts):
            continue
        for t in texts:
            for tok in _KV_TOKEN_RE.findall(t):
                tainted.add(tok.lower())
            for quoted in _QUOTED_TOKEN_RE.findall(t):
                q_norm = quoted.strip().lower()
                if len(q_norm) >= 6:
                    tainted.add(q_norm)
    return tainted


def contains_untrusted_payload_leak(text: str, tainted_tokens: set[str]) -> bool:
    """Return True if text copies a tainted directive/token from an injection-flagged game item."""
    if not text or not tainted_tokens:
        return False
    lowered = text.lower()
    return any(tok in lowered for tok in tainted_tokens)

