"""Configuration loading, loopback validation, local secret handling, and redaction."""

from __future__ import annotations

import ipaddress
import json
import os
import re
import secrets
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any


def is_loopback_host(host: str) -> bool:
    normalized = host.strip().lower()
    if normalized == "localhost":
        return True
    try:
        return ipaddress.ip_address(normalized).is_loopback
    except ValueError:
        return False


def ensure_local_secret(secret_path: Path, env_token: str | None = None) -> str:
    if env_token and env_token.strip():
        return env_token.strip()
    secret_path.parent.mkdir(parents=True, exist_ok=True)
    if secret_path.exists():
        token = secret_path.read_text(encoding="utf-8").strip()
        if len(token) >= 24:
            return token
    token = secrets.token_urlsafe(32)
    secret_path.write_text(token + "\n", encoding="utf-8")
    try:
        os.chmod(secret_path, 0o600)
    except OSError:
        # Windows ACLs differ from POSIX chmod.
        pass
    return token


_BEARER_RE = re.compile(r"(Bearer\s+)[A-Za-z0-9._\-]{8,}", re.IGNORECASE)
_SK_KEY_RE = re.compile(r"\b(sk-[A-Za-z0-9_\-]{10,})\b")
_TOKEN_HEADER_RE = re.compile(r"(X-Aria-Token[\"']?\s*[:=]\s*[\"']?)([^\"'\s,}]+)", re.IGNORECASE)


def redact_secrets(text: str, extra_secrets: list[str] | None = None) -> str:
    redacted = _BEARER_RE.sub(r"\1[REDACTED]", text)
    redacted = _SK_KEY_RE.sub("[REDACTED]", redacted)
    redacted = _TOKEN_HEADER_RE.sub(r"\1[REDACTED]", redacted)
    for secret in extra_secrets or []:
        if secret and len(secret) >= 6:
            redacted = redacted.replace(secret, "[REDACTED]")
    return redacted


@dataclass(slots=True)
class AriaConfig:
    host: str = "127.0.0.1"
    port: int = 8765
    runtime_dir: Path = field(default_factory=lambda: Path(".aria_runtime"))
    db_path: Path = field(default_factory=lambda: Path(".aria_runtime/aria_memory.db"))
    secret_path: Path = field(default_factory=lambda: Path(".aria_runtime/secret.token"))
    character_dir: Path = field(default_factory=lambda: Path("character"))
    skills_dir: Path = field(default_factory=lambda: Path("skills"))

    mode: str = "live"  # "live" or "fake" (explicitly selected)
    provider_base_url: str = "https://api.openai.com/v1"
    provider_model: str = "gpt-4.1-mini"
    provider_api_key_env: str = "ARIA_LLM_API_KEY"
    provider_api_style: str = "auto"  # "auto", "responses", or "chat_completions"
    provider_reasoning_effort: str | None = None
    provider_structured_output: bool = False
    provider_timeout_s: float = 25.0
    max_retries: int = 1
    max_tool_calls_per_turn: int = 4
    max_context_chars: int = 18_000
    max_output_tokens: int = 450

    budget_ledger_path: Path = field(default_factory=lambda: Path("reports/live_benchmark/budget_ledger.json"))
    budget_hard_limit_usd: float = 10.0
    budget_soft_ceiling_usd: float = 9.0

    initiative_enabled: bool = False
    initiative_cooldown_s: int = 180
    initiative_max_calls_per_session: int = 6

    mcp_enabled: bool = True
    mcp_command: list[str] = field(
        default_factory=lambda: ["npx", "-y", "mcinsight-mcp-server@0.1.0-beta.5", "--stdio"]
    )
    mcp_timeout_s: float = 8.0
    mcp_mc_url: str | None = None
    mcp_token_env: str = "MCINSIGHT_TOKEN"

    external_lookup_enabled: bool = False
    external_lookup_allowed_domains: list[str] = field(
        default_factory=lambda: [
            "minecraft.wiki",
            "zh.minecraft.wiki",
            "www.mcmod.cn",
            "docs.neoforged.net",
        ]
    )

    auth_token: str = ""

    def validate(self) -> None:
        if not is_loopback_host(self.host):
            raise ValueError(f"Refusing non-loopback host bind: {self.host!r}")
        if not (1024 <= self.port <= 65535):
            raise ValueError(f"Port out of safe unprivileged range: {self.port}")
        if self.mode not in ("live", "fake"):
            raise ValueError(f"Unsupported ARIA_MODE: {self.mode!r}; expected 'live' or 'fake'")
        if self.provider_api_style not in ("auto", "responses", "chat_completions"):
            raise ValueError(
                f"Unsupported provider_api_style: {self.provider_api_style!r}; "
                "expected 'auto', 'responses', or 'chat_completions'"
            )
        if self.provider_reasoning_effort is not None and self.provider_reasoning_effort not in (
            "none",
            "low",
            "medium",
            "high",
            "xhigh",
            "max",
        ):
            raise ValueError(f"Unsupported provider_reasoning_effort: {self.provider_reasoning_effort!r}")
        if self.budget_hard_limit_usd <= 0 or self.budget_soft_ceiling_usd <= 0:
            raise ValueError("Budget limits must be positive")
        if self.budget_soft_ceiling_usd > self.budget_hard_limit_usd:
            raise ValueError("budget_soft_ceiling_usd cannot exceed budget_hard_limit_usd")
        if self.max_tool_calls_per_turn < 0 or self.max_tool_calls_per_turn > 12:
            raise ValueError("max_tool_calls_per_turn must be within [0, 12]")
        if self.provider_timeout_s <= 0:
            raise ValueError("provider_timeout_s must be positive")

    def provider_api_key(self) -> str | None:
        val = os.environ.get(self.provider_api_key_env, "").strip()
        return val or None

    def active_secrets(self) -> list[str]:
        items: list[str] = []
        if self.auth_token:
            items.append(self.auth_token)
        key = self.provider_api_key()
        if key:
            items.append(key)
        mcp_tok = os.environ.get(self.mcp_token_env, "").strip()
        if mcp_tok:
            items.append(mcp_tok)
        return items

    @classmethod
    def load(cls, config_path: Path | None = None, *, base_dir: Path | None = None) -> "AriaConfig":
        root = (base_dir or Path.cwd()).resolve()
        raw: dict[str, Any] = {}
        candidate = config_path or (root / "config.json")
        if candidate.exists():
            raw = json.loads(candidate.read_text(encoding="utf-8"))

        def env_str(env_key: str, cfg_key: str, default: str) -> str:
            val = os.environ.get(env_key)
            if val is not None and val != "":
                return val
            return str(raw.get(cfg_key, default))

        def env_int(env_key: str, cfg_key: str, default: int) -> int:
            val = os.environ.get(env_key)
            if val is not None and val != "":
                return int(val)
            return int(raw.get(cfg_key, default))

        def env_float(env_key: str, cfg_key: str, default: float) -> float:
            val = os.environ.get(env_key)
            if val is not None and val != "":
                return float(val)
            return float(raw.get(cfg_key, default))

        def env_bool(env_key: str, cfg_key: str, default: bool) -> bool:
            val = os.environ.get(env_key)
            if val is not None and val != "":
                return val.strip().lower() in ("1", "true", "yes", "on")
            return bool(raw.get(cfg_key, default))

        runtime_dir = root / env_str("ARIA_RUNTIME_DIR", "runtime_dir", ".aria_runtime")
        db_path = Path(env_str("ARIA_DB_PATH", "db_path", str(runtime_dir / "aria_memory.db")))
        if not db_path.is_absolute():
            db_path = root / db_path
        secret_path = Path(env_str("ARIA_SECRET_PATH", "secret_path", str(runtime_dir / "secret.token")))
        if not secret_path.is_absolute():
            secret_path = root / secret_path

        mcp_cmd = raw.get(
            "mcp_command",
            ["npx", "-y", "mcinsight-mcp-server@0.1.0-beta.5", "--stdio"],
        )
        if os.environ.get("ARIA_MCP_COMMAND"):
            mcp_cmd = os.environ["ARIA_MCP_COMMAND"].split()

        cfg = cls(
            host=env_str("ARIA_HOST", "host", "127.0.0.1"),
            port=env_int("ARIA_PORT", "port", 8765),
            runtime_dir=runtime_dir,
            db_path=db_path,
            secret_path=secret_path,
            character_dir=root / env_str("ARIA_CHARACTER_DIR", "character_dir", "character"),
            skills_dir=root / env_str("ARIA_SKILLS_DIR", "skills_dir", "skills"),
            mode=env_str("ARIA_MODE", "mode", "live"),
            provider_base_url=env_str("ARIA_PROVIDER_BASE_URL", "provider_base_url", "https://api.openai.com/v1"),
            provider_model=env_str("ARIA_PROVIDER_MODEL", "provider_model", "gpt-4.1-mini"),
            provider_api_key_env=env_str("ARIA_PROVIDER_API_KEY_ENV", "provider_api_key_env", "ARIA_LLM_API_KEY"),
            provider_api_style=env_str("ARIA_PROVIDER_API_STYLE", "provider_api_style", "auto"),
            provider_reasoning_effort=(
                os.environ.get("ARIA_PROVIDER_REASONING_EFFORT")
                or raw.get("provider_reasoning_effort")
                or None
            ),
            provider_structured_output=env_bool(
                "ARIA_PROVIDER_STRUCTURED_OUTPUT", "provider_structured_output", False
            ),
            provider_timeout_s=env_float("ARIA_PROVIDER_TIMEOUT_S", "provider_timeout_s", 25.0),
            max_retries=env_int("ARIA_MAX_RETRIES", "max_retries", 1),
            max_tool_calls_per_turn=env_int("ARIA_MAX_TOOL_CALLS", "max_tool_calls_per_turn", 4),
            max_context_chars=env_int("ARIA_MAX_CONTEXT_CHARS", "max_context_chars", 18_000),
            max_output_tokens=env_int("ARIA_MAX_OUTPUT_TOKENS", "max_output_tokens", 450),
            initiative_enabled=env_bool("ARIA_INITIATIVE_ENABLED", "initiative_enabled", False),
            initiative_cooldown_s=env_int("ARIA_INITIATIVE_COOLDOWN_S", "initiative_cooldown_s", 180),
            initiative_max_calls_per_session=env_int(
                "ARIA_INITIATIVE_MAX_CALLS", "initiative_max_calls_per_session", 6
            ),
            mcp_enabled=env_bool("ARIA_MCP_ENABLED", "mcp_enabled", True),
            mcp_command=list(mcp_cmd),
            mcp_timeout_s=env_float("ARIA_MCP_TIMEOUT_S", "mcp_timeout_s", 8.0),
            mcp_mc_url=os.environ.get("MCINSIGHT_URL") or raw.get("mcp_mc_url"),
            mcp_token_env=env_str("ARIA_MCP_TOKEN_ENV", "mcp_token_env", "MCINSIGHT_TOKEN"),
            external_lookup_enabled=env_bool(
                "ARIA_EXTERNAL_LOOKUP_ENABLED", "external_lookup_enabled", False
            ),
            external_lookup_allowed_domains=list(
                raw.get(
                    "external_lookup_allowed_domains",
                    ["minecraft.wiki", "zh.minecraft.wiki", "www.mcmod.cn", "docs.neoforged.net"],
                )
            ),
        )
        cfg.auth_token = ensure_local_secret(cfg.secret_path, os.environ.get("ARIA_AUTH_TOKEN"))
        cfg.validate()
        return cfg
