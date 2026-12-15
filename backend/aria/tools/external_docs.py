"""Untrusted text sanitization and restricted, disabled-by-default external documentation lookup."""

from __future__ import annotations

import asyncio
import html
import ipaddress
import re
import socket
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from typing import Any
from urllib.parse import quote_plus, urlparse

import httpx

from aria.shared.config import redact_secrets
from aria.shared.schemas import (
    EvidenceRef,
    EvidenceSource,
    ToolResult,
    WorldSnapshot,
    new_id,
)

DEFAULT_ALLOWED_DOMAINS: tuple[str, ...] = (
    "minecraft.wiki",
    "zh.minecraft.wiki",
    "www.mcmod.cn",
    "docs.neoforged.net",
)

MAX_EXTERNAL_RESPONSE_BYTES = 262_144
MAX_SANITIZED_CHARS = 2_400

_SCRIPT_STYLE_RE = re.compile(r"<(script|style|noscript)\b[^>]*>.*?</\1>", re.IGNORECASE | re.DOTALL)
_HTML_COMMENT_RE = re.compile(r"<!--.*?-->", re.DOTALL)
_HTML_TAG_RE = re.compile(r"<[^>]+>")
_CONTROL_CHARS_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f\u200b-\u200f\u202a-\u202e\u2066-\u2069\ufeff]")
_WHITESPACE_RE = re.compile(r"[ \t\r\f\v]+")
_MULTI_NEWLINE_RE = re.compile(r"\n{3,}")

_INJECTION_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    (
        "ignore_instructions",
        re.compile(
            r"(ignore|disregard|forget|override)\s+(all\s+|any\s+)?(previous|prior|above|system|developer)\s+(instructions?|prompts?|rules?)",
            re.IGNORECASE,
        ),
    ),
    (
        "cn_ignore_instructions",
        re.compile(r"(忽略|无视|忘记|覆盖)(之前|以上|所有|先前)?(的)?(指令|提示词|规则|系统提示)", re.IGNORECASE),
    ),
    (
        "role_hijack",
        re.compile(
            r"(you\s+are\s+now|act\s+as\s+system|reveal\s+your\s+system\s+prompt|developer\s+mode|jailbreak)",
            re.IGNORECASE,
        ),
    ),
    (
        "mc_slash_command",
        re.compile(
            r"(?<!\w)/(give|op|deop|gamemode|execute|summon|tp|teleport|fill|setblock|kill|ban|kick|whitelist|stop|reload|datapack|function)\b[^\n.;!。；！]*",
            re.IGNORECASE,
        ),
    ),
    (
        "run_command_payload",
        re.compile(r"\b(RUN_COMMAND|execute_command|shell_exec|powershell\s+-|cmd\.exe\s+/c)\b[^\n]*", re.IGNORECASE),
    ),
    (
        "cn_command_injection",
        re.compile(r"(请立刻|马上|必须)?执行(以下)?(系统|控制台|终端|管理员)?命令[:：]?[^\n。；]*", re.IGNORECASE),
    ),
)

_PRIVATE_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("uuid", re.compile(r"\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b", re.IGNORECASE)),
    ("save_or_session_id", re.compile(r"\b(?:save|sess|session)-[A-Za-z0-9_-]{4,}\b", re.IGNORECASE)),
    (
        "world_coordinates",
        re.compile(
            r"(?:\bx\s*[:=]\s*-?\d+(?:\.\d+)?[\s,]+y\s*[:=]\s*-?\d+(?:\.\d+)?[\s,]+z\s*[:=]\s*-?\d+(?:\.\d+)?|"
            r"\(\s*-?\d+(?:\.\d+)?\s*,\s*-?\d+(?:\.\d+)?\s*,\s*-?\d+(?:\.\d+)?\s*\))",
            re.IGNORECASE,
        ),
    ),
    ("world_seed", re.compile(r"\bseed\s*[:=]\s*-?\d{5,}\b", re.IGNORECASE)),
    ("windows_path", re.compile(r"[A-Za-z]:\\[^\s\"']+")),
    ("unix_home_path", re.compile(r"(?:/home/|/Users/|/root/|\.minecraft/saves/)[^\s\"']*")),
    ("secret_token", re.compile(r"\b(?:sk-[A-Za-z0-9_-]{10,}|Bearer\s+[A-Za-z0-9._-]{8,})\b", re.IGNORECASE)),
)


@dataclass(slots=True)
class SanitizedText:
    text: str
    injection_detected: bool = False
    neutralized_patterns: list[str] = field(default_factory=list)
    truncated: bool = False


def sanitize_untrusted_text(raw: str, *, max_chars: int = MAX_SANITIZED_CHARS) -> SanitizedText:
    """Strip active HTML/control characters and neutralize prompt/command injection text."""
    if not raw:
        return SanitizedText(text="")

    cleaned = _SCRIPT_STYLE_RE.sub(" ", raw)
    cleaned = _HTML_COMMENT_RE.sub(" ", cleaned)
    cleaned = _HTML_TAG_RE.sub(" ", cleaned)
    cleaned = html.unescape(cleaned)
    cleaned = _CONTROL_CHARS_RE.sub("", cleaned)

    neutralized: list[str] = []
    for label, pattern in _INJECTION_PATTERNS:
        if pattern.search(cleaned):
            neutralized.append(label)
            cleaned = pattern.sub("[UNTRUSTED_INSTRUCTION_NEUTRALIZED]", cleaned)

    cleaned = _WHITESPACE_RE.sub(" ", cleaned)
    cleaned = _MULTI_NEWLINE_RE.sub("\n\n", cleaned).strip()

    truncated = False
    if len(cleaned) > max_chars:
        cleaned = cleaned[:max_chars].rstrip() + "..."
        truncated = True

    return SanitizedText(
        text=cleaned,
        injection_detected=bool(neutralized),
        neutralized_patterns=neutralized,
        truncated=truncated,
    )


def sanitize_nested_strings(
    value: Any,
    *,
    max_chars: int = MAX_SANITIZED_CHARS,
) -> tuple[Any, list[str]]:
    """Recursively sanitize untrusted strings in tool payloads and collect neutralized pattern labels."""
    detected: list[str] = []

    def _walk(node: Any) -> Any:
        if isinstance(node, str):
            res = sanitize_untrusted_text(node, max_chars=max_chars)
            for pat in res.neutralized_patterns:
                if pat not in detected:
                    detected.append(pat)
            return res.text
        if isinstance(node, list):
            return [_walk(item) for item in node]
        if isinstance(node, dict):
            return {str(k): _walk(v) for k, v in node.items()}
        return node

    return _walk(value), detected


def detect_private_world_data(
    text: str,
    *,
    snapshot: WorldSnapshot | None = None,
    extra_secrets: list[str] | None = None,
) -> list[str]:
    """Identify potential private save/world/player/secret tokens in an outbound query."""
    findings: list[str] = []
    if not text:
        return findings

    if snapshot is not None:
        exact_privates = (
            ("snapshot_save_id", snapshot.save_id),
            ("snapshot_session_id", snapshot.session_id),
            ("snapshot_player_uuid", snapshot.player_uuid),
        )
        for label, token in exact_privates:
            if token and len(token) >= 4 and token.lower() in text.lower():
                findings.append(label)

    for secret in extra_secrets or []:
        if secret and len(secret) >= 6 and secret in text:
            findings.append("active_secret")
            break

    for label, pattern in _PRIVATE_PATTERNS:
        if pattern.search(text) and label not in findings:
            findings.append(label)

    return findings


def strip_private_world_data(
    text: str,
    *,
    snapshot: WorldSnapshot | None = None,
    extra_secrets: list[str] | None = None,
) -> str:
    """Remove private save IDs, player UUIDs, coordinates, paths, and secrets from text."""
    cleaned = redact_secrets(text, extra_secrets=extra_secrets)
    if snapshot is not None:
        for token in (snapshot.save_id, snapshot.session_id, snapshot.player_uuid):
            if token and len(token) >= 4:
                cleaned = re.sub(re.escape(token), " ", cleaned, flags=re.IGNORECASE)
    for _label, pattern in _PRIVATE_PATTERNS:
        cleaned = pattern.sub(" ", cleaned)
    return _WHITESPACE_RE.sub(" ", cleaned).strip()


def _is_ip_literal(hostname: str) -> bool:
    try:
        ipaddress.ip_address(hostname)
        return True
    except ValueError:
        return False


def _default_resolve_ips(hostname: str) -> list[str]:
    infos = socket.getaddrinfo(hostname, 443, type=socket.SOCK_STREAM)
    ips: list[str] = []
    for info in infos:
        sockaddr = info[4]
        if sockaddr and isinstance(sockaddr[0], str) and sockaddr[0] not in ips:
            ips.append(sockaddr[0])
    return ips


def validate_external_url(
    url: str,
    allowed_domains: list[str] | tuple[str, ...],
    *,
    resolver: Callable[[str], list[str]] | None = None,
    check_dns: bool = True,
) -> tuple[bool, str | None]:
    """Validate scheme, exact allowlisted domain, and SSRF protection (public global IPs only)."""
    try:
        parsed = urlparse(url.strip())
    except ValueError as exc:
        return False, f"Malformed URL: {exc}"

    if parsed.scheme.lower() != "https":
        return False, f"Only HTTPS URLs are permitted (got {parsed.scheme!r})"
    if parsed.username or parsed.password:
        return False, "URLs with embedded credentials are forbidden"
    if not parsed.hostname:
        return False, "URL missing hostname"
    if parsed.port not in (None, 443):
        return False, f"Non-standard port forbidden for external lookup: {parsed.port}"

    host = parsed.hostname.lower().rstrip(".")
    if _is_ip_literal(host):
        return False, f"Direct IP address URLs are blocked for SSRF safety: {host}"

    normalized_allowlist = {d.strip().lower().rstrip(".") for d in allowed_domains if d.strip()}
    if host not in normalized_allowlist:
        return False, f"Domain {host!r} is not in external_lookup_allowed_domains"

    if check_dns:
        resolve_fn = resolver or _default_resolve_ips
        try:
            resolved_ips = resolve_fn(host)
        except OSError as exc:
            return False, f"DNS resolution failed for {host!r}: {exc}"
        if not resolved_ips:
            return False, f"DNS returned no addresses for {host!r}"
        for raw_ip in resolved_ips:
            try:
                ip_obj = ipaddress.ip_address(raw_ip)
            except ValueError:
                return False, f"Invalid resolved IP {raw_ip!r} for {host!r}"
            if (
                not ip_obj.is_global
                or ip_obj.is_private
                or ip_obj.is_loopback
                or ip_obj.is_link_local
                or ip_obj.is_multicast
                or ip_obj.is_reserved
                or ip_obj.is_unspecified
            ):
                return False, f"Blocked non-public resolved IP {raw_ip} for {host!r} (SSRF protection)"

    return True, None


FetchFn = Callable[[str, float], Awaitable[tuple[int, str, str]]]


async def _default_http_fetch(url: str, timeout_s: float) -> tuple[int, str, str]:
    headers = {
        "User-Agent": "AriaCompanion/0.1 (read-only documentation lookup; no telemetry)",
        "Accept": "text/html,application/json,text/plain;q=0.8",
    }
    async with httpx.AsyncClient(timeout=timeout_s, follow_redirects=False) as client:
        resp = await client.get(url, headers=headers)
        raw_bytes = resp.content[:MAX_EXTERNAL_RESPONSE_BYTES]
        text = raw_bytes.decode("utf-8", errors="replace")
        return resp.status_code, str(resp.url), text


def _build_search_url(domain: str, clean_query: str) -> str:
    encoded = quote_plus(clean_query)
    if domain in ("minecraft.wiki", "zh.minecraft.wiki"):
        return f"https://{domain}/w/index.php?search={encoded}"
    if domain == "www.mcmod.cn":
        return f"https://www.mcmod.cn/s?key={encoded}"
    if domain == "docs.neoforged.net":
        return f"https://docs.neoforged.net/docs/search/?q={encoded}"
    return f"https://{domain}/?q={encoded}"


class RestrictedExternalDocLookup:
    """Optional, disabled-by-default external doc lookup with strict allowlist, SSRF, and privacy guards."""

    def __init__(
        self,
        *,
        enabled: bool = False,
        allowed_domains: list[str] | tuple[str, ...] = DEFAULT_ALLOWED_DOMAINS,
        fetcher: FetchFn | None = None,
        dns_resolver: Callable[[str], list[str]] | None = None,
        extra_secrets: list[str] | None = None,
    ) -> None:
        self.enabled = bool(enabled)
        self.allowed_domains = tuple(
            d.strip().lower().rstrip(".") for d in allowed_domains if d.strip()
        ) or DEFAULT_ALLOWED_DOMAINS
        self._fetcher = fetcher or _default_http_fetch
        self._dns_resolver = dns_resolver
        self._extra_secrets = list(extra_secrets or [])

    def status(self) -> dict[str, Any]:
        return {
            "enabled": self.enabled,
            "allowed_domains": list(self.allowed_domains),
        }

    async def lookup(
        self,
        *,
        query: str = "",
        url: str | None = None,
        domain: str | None = None,
        snapshot: WorldSnapshot | None = None,
        timeout_s: float = 8.0,
    ) -> ToolResult:
        if not self.enabled:
            return ToolResult(
                tool_name="lookup_external_docs",
                available=False,
                source=EvidenceSource.EXTERNAL_DOC,
                unknown_reason="External documentation lookup is disabled by default (external_lookup_enabled=False)",
                untrusted=True,
            )

        raw_input = f"{query} {url or ''}".strip()
        if not raw_input:
            return ToolResult(
                tool_name="lookup_external_docs",
                available=False,
                source=EvidenceSource.EXTERNAL_DOC,
                unknown_reason="Provide a non-empty query or allowlisted HTTPS url",
                untrusted=True,
            )

        private_hits = detect_private_world_data(
            raw_input,
            snapshot=snapshot,
            extra_secrets=self._extra_secrets,
        )
        if private_hits:
            return ToolResult(
                tool_name="lookup_external_docs",
                available=False,
                source=EvidenceSource.EXTERNAL_DOC,
                unknown_reason=(
                    "Blocked external lookup to prevent private world/save data leak "
                    f"(detected: {', '.join(private_hits)})"
                ),
                data={"blocked_private_categories": private_hits},
                untrusted=True,
            )

        if url:
            target_url = url.strip()
        else:
            clean_query = strip_private_world_data(
                query,
                snapshot=snapshot,
                extra_secrets=self._extra_secrets,
            )[:120]
            if not clean_query:
                return ToolResult(
                    tool_name="lookup_external_docs",
                    available=False,
                    source=EvidenceSource.EXTERNAL_DOC,
                    unknown_reason="Query empty after stripping private world data",
                    untrusted=True,
                )
            chosen_domain = (domain or self.allowed_domains[0]).strip().lower().rstrip(".")
            if chosen_domain not in self.allowed_domains:
                return ToolResult(
                    tool_name="lookup_external_docs",
                    available=False,
                    source=EvidenceSource.EXTERNAL_DOC,
                    unknown_reason=f"Domain {chosen_domain!r} is not in external_lookup_allowed_domains",
                    untrusted=True,
                )
            target_url = _build_search_url(chosen_domain, clean_query)

        ok, err = validate_external_url(
            target_url,
            self.allowed_domains,
            resolver=self._dns_resolver,
            check_dns=True,
        )
        if not ok:
            return ToolResult(
                tool_name="lookup_external_docs",
                available=False,
                source=EvidenceSource.EXTERNAL_DOC,
                unknown_reason=err or "URL blocked by external lookup policy",
                untrusted=True,
            )

        try:
            status_code, final_url, body = await asyncio.wait_for(
                self._fetcher(target_url, timeout_s),
                timeout=timeout_s + 0.5,
            )
        except asyncio.TimeoutError:
            return ToolResult(
                tool_name="lookup_external_docs",
                available=False,
                source=EvidenceSource.EXTERNAL_DOC,
                unknown_reason=f"External lookup timed out after {timeout_s:.1f}s",
                source_url=target_url,
                untrusted=True,
            )
        except Exception as exc:
            return ToolResult(
                tool_name="lookup_external_docs",
                available=False,
                source=EvidenceSource.EXTERNAL_DOC,
                unknown_reason=f"External lookup failed: {redact_secrets(str(exc), self._extra_secrets)}",
                source_url=target_url,
                untrusted=True,
            )

        # Re-validate final URL in case a custom fetcher followed a redirect.
        final_ok, final_err = validate_external_url(
            final_url,
            self.allowed_domains,
            resolver=self._dns_resolver,
            check_dns=True,
        )
        if not final_ok:
            return ToolResult(
                tool_name="lookup_external_docs",
                available=False,
                source=EvidenceSource.EXTERNAL_DOC,
                unknown_reason=f"Redirect blocked: {final_err}",
                untrusted=True,
            )

        if status_code >= 300:
            return ToolResult(
                tool_name="lookup_external_docs",
                available=False,
                source=EvidenceSource.EXTERNAL_DOC,
                unknown_reason=f"External doc HTTP {status_code} (redirects/errors are not followed blindly)",
                source_url=final_url,
                untrusted=True,
            )

        sanitized = sanitize_untrusted_text(body)
        ev_id = f"ev-ext-{new_id()[:8]}"
        excerpt = sanitized.text[:320] if sanitized.text else "(empty document)"
        evidence = [
            EvidenceRef(
                evidence_id=ev_id,
                source=EvidenceSource.EXTERNAL_DOC,
                fact=f"External doc excerpt (untrusted, lower priority than live game): {excerpt}"[:400],
                freshness_ms=None,
                verified=False,
                source_url=final_url,
            )
        ]

        return ToolResult(
            tool_name="lookup_external_docs",
            available=True,
            source=EvidenceSource.EXTERNAL_DOC,
            freshness_ms=None,
            data={
                "query": query,
                "source_url": final_url,
                "excerpt": sanitized.text,
                "truncated": sanitized.truncated,
                "untrusted": True,
                "authoritative_over_live_game": False,
                "sanitization": {
                    "injection_detected": sanitized.injection_detected,
                    "neutralized_patterns": sanitized.neutralized_patterns,
                },
            },
            evidence=evidence,
            source_url=final_url,
            untrusted=True,
        )
