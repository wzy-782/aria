"""Tests for PromptLoader and headless CLI (smoke and interactive demo)."""

from __future__ import annotations

from pathlib import Path

from aria.providers import DeterministicFakeProvider
from aria.runtime.cli import run_cli
from aria.runtime.prompt_loader import PromptLoader
from aria.shared.config import AriaConfig
from backend.tests.runtime.doubles import (
    FIXTURES_DIR,
    InMemoryStoreDouble,
    StubPlannerDouble,
    StubToolRegistryDouble,
)


def test_prompt_loader_defaults_disk_overrides_and_path_traversal_guard(tmp_path: Path) -> None:
    char_dir = tmp_path / "character"
    skills_dir = tmp_path / "skills"

    # 1. Missing directories -> clean defaults
    loader = PromptLoader(char_dir, skills_dir)
    loaded_default = loader.load(["exploration", "equipment"])
    assert loaded_default.loaded_from_disk == []
    assert "Aria" in loaded_default.soul
    assert "exploration" in loaded_default.skills
    assert "equipment" in loaded_default.skills

    # 2. Disk UTF-8 overrides loaded cleanly; path traversal rejected
    char_dir.mkdir()
    skills_dir.mkdir()
    (tmp_path / "secret.md").write_text("TOP SECRET SHOULD NEVER LOAD", encoding="utf-8")
    (char_dir / "SOUL.md").write_text("自定义制图师灵魂测试", encoding="utf-8")
    (skills_dir / "exploration.md").write_text("自定义探索指引测试", encoding="utf-8")

    loaded_disk = loader.load(["exploration", "../secret", "/etc/passwd", "exploration.md"])
    assert loaded_disk.soul == "自定义制图师灵魂测试"
    assert loaded_disk.skills == {"exploration": "自定义探索指引测试"}
    assert "character/SOUL.md" in loaded_disk.loaded_from_disk
    assert "skills/exploration.md" in loaded_disk.loaded_from_disk

    sys_prompt = loader.build_system_prompt(["exploration"], max_chars=2500)
    assert "自定义制图师灵魂测试" in sys_prompt
    assert "TOP SECRET" not in sys_prompt
    assert "UNTRUSTED DATA" in sys_prompt


def test_cli_smoke_and_interactive_demo(tmp_path: Path) -> None:
    def cfg_loader(_path: Path | None) -> AriaConfig:
        return AriaConfig(
            runtime_dir=tmp_path,
            db_path=tmp_path / "mem.db",
            secret_path=tmp_path / "secret.token",
            character_dir=tmp_path / "character",
            skills_dir=tmp_path / "skills",
            mode="fake",
            auth_token="cli-test-token-1234567890abcdef",
        )

    memory = InMemoryStoreDouble()
    tools = StubToolRegistryDouble()
    outputs: list[str] = []

    # 1. Fixture-driven smoke test
    rc = run_cli(
        [
            "--mode",
            "fake",
            "smoke",
            "--fixture",
            str(FIXTURES_DIR / "chinese_dialogue_roundtrip.json"),
        ],
        config_loader=cfg_loader,
        provider_factory=lambda _c: DeterministicFakeProvider(),
        planner_factory=lambda _c: StubPlannerDouble(recommended_tools=["lookup_recipe"]),
        memory_factory=lambda _c: memory,
        tools_factory=lambda _c: tools,
        output_fn=outputs.append,
    )
    assert rc == 0
    assert memory.initialized and memory.closed
    assert tools.started and tools.shutdown_called
    combined = "\n".join(outputs)
    assert "FAKE 模拟" in combined
    assert "我们接下来干嘛？" in combined

    # 2. Interactive demo with dialogue, /usage, /save, /export, /quit
    demo_outputs: list[str] = []
    scripted_inputs = iter(["我们接下来干嘛？", "/usage", "/save demo-save-002", "/export", "/quit"])
    rc_demo = run_cli(
        [
            "--mode",
            "fake",
            "demo",
            "--fixture",
            str(FIXTURES_DIR / "chinese_dialogue_roundtrip.json"),
        ],
        config_loader=cfg_loader,
        provider_factory=lambda _c: DeterministicFakeProvider(),
        planner_factory=lambda _c: StubPlannerDouble(),
        memory_factory=lambda _c: InMemoryStoreDouble(),
        tools_factory=lambda _c: StubToolRegistryDouble(),
        input_fn=lambda _prompt: next(scripted_inputs),
        output_fn=demo_outputs.append,
    )
    assert rc_demo == 0
    demo_text = "\n".join(demo_outputs)
    assert "demo-save-002" in demo_text
    assert "本会话用量" in demo_text
    assert "已退出" in demo_text
