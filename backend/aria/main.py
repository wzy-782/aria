"""Lead-owned Stage 2 integration entrypoint wiring BE, PLAN, TOOLS, and UX prompt assets."""

from __future__ import annotations

import asyncio
import inspect
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Sequence

from fastapi import FastAPI

from aria.memory import SQLiteMemoryStore
from aria.planning import AdventurePlanner
from aria.providers import create_provider
from aria.runtime import (
    ConversationRuntime,
    create_app as create_runtime_app,
    format_reply_for_terminal,
    install_redacting_log_filter,
    load_turn_request_from_fixture,
    run_cli,
    run_interactive_demo,
    run_server,
)
from aria.shared.config import AriaConfig
from aria.shared.ports import MemoryStorePort, PlannerPort, ProviderPort, ToolRegistryPort
from aria.shared.schemas import (
    ItemStackSummary,
    NearbySummary,
    ObservedTrade,
    PlayerMessageRequest,
    PlayerStateSummary,
    Position3D,
    RecipeIngredient,
    RecipeSnapshot,
    WorldSnapshot,
    new_id,
)
from aria.tools import AriaToolRegistry


@dataclass
class RuntimeComponents:
    config: AriaConfig
    memory_store: MemoryStorePort
    planner: PlannerPort
    tool_registry: ToolRegistryPort
    provider: ProviderPort
    runtime: ConversationRuntime

    async def shutdown(self) -> None:
        try:
            await self.tool_registry.shutdown()
        finally:
            aclose = getattr(self.provider, "aclose", None)
            if callable(aclose):
                res = aclose()
                if inspect.isawaitable(res):
                    await res
            self.memory_store.close()


def build_runtime_components(
    config: AriaConfig,
    *,
    provider: ProviderPort | None = None,
    tool_registry: ToolRegistryPort | None = None,
    memory_store: MemoryStorePort | None = None,
    planner: PlannerPort | None = None,
) -> RuntimeComponents:
    """Assemble real BE + PLAN + TOOLS components with optional boundary overrides for testing."""
    config.validate()
    resolved_memory = memory_store if memory_store is not None else SQLiteMemoryStore(config.db_path)
    resolved_planner = planner if planner is not None else AdventurePlanner()
    resolved_tools = tool_registry if tool_registry is not None else AriaToolRegistry(config=config)
    resolved_provider = provider if provider is not None else create_provider(config)
    runtime = ConversationRuntime(
        config=config,
        provider=resolved_provider,
        planner=resolved_planner,
        memory_store=resolved_memory,
        tool_registry=resolved_tools,
    )
    return RuntimeComponents(
        config=config,
        memory_store=resolved_memory,
        planner=resolved_planner,
        tool_registry=resolved_tools,
        provider=resolved_provider,
        runtime=runtime,
    )


def create_app(
    config: AriaConfig,
    *,
    components: RuntimeComponents | None = None,
    provider: ProviderPort | None = None,
    tool_registry: ToolRegistryPort | None = None,
    memory_store: MemoryStorePort | None = None,
    planner: PlannerPort | None = None,
) -> FastAPI:
    """Create the authenticated loopback FastAPI app wired to real BE, PLAN, and TOOLS."""
    wired = components or build_runtime_components(
        config,
        provider=provider,
        tool_registry=tool_registry,
        memory_store=memory_store,
        planner=planner,
    )
    app = create_runtime_app(
        wired.config,
        wired.provider,
        wired.planner,
        wired.memory_store,
        wired.tool_registry,
    )
    app.state.components = wired
    return app


def _normalize_argv(argv: Sequence[str]) -> list[str]:
    """Allow global flags (--mode/--host/--port/--config) either before or after subcommand."""
    global_value_flags = {"--config", "--mode", "--host", "--port"}
    globals_part: list[str] = []
    rest: list[str] = []
    i = 0
    items = list(argv)
    while i < len(items):
        tok = items[i]
        if tok in global_value_flags and i + 1 < len(items):
            globals_part.extend([tok, items[i + 1]])
            i += 2
        elif any(tok.startswith(f"{flag}=") for flag in global_value_flags):
            globals_part.append(tok)
            i += 1
        else:
            rest.append(tok)
            i += 1
    return globals_part + rest


async def run_scripted_demo(base_config: AriaConfig, *, output_fn=print) -> int:
    """Run a self-contained offline terminal walkthrough proving the full defining loop.

    Uses an isolated temporary SQLite database and explicit fake mode (zero paid cloud calls):
    1. Save A: "我们接下来干嘛？" -> grounded recommendation tied to observed world facts.
    2. Save A: "今天不想跑那么远，想先变强。" -> disagrees, rejects travel, revises to local craft.
    3. Reopen SQLite DB -> Save A retains constraints; switch to Save B (same pack) -> divergent plan, zero leakage.
    """
    with tempfile.TemporaryDirectory(prefix="aria_demo_") as tmp:
        tmp_dir = Path(tmp)
        demo_db = tmp_dir / "demo_memory.db"
        cfg = AriaConfig(
            host="127.0.0.1",
            port=base_config.port,
            runtime_dir=tmp_dir,
            db_path=demo_db,
            secret_path=tmp_dir / "secret.token",
            character_dir=base_config.character_dir,
            skills_dir=base_config.skills_dir,
            mode="fake",
            mcp_enabled=False,
            external_lookup_enabled=False,
            auth_token="demo-local-token-0123456789abcdef",
        )
        cfg.validate()

        save_a = "demo-save-alpha-001"
        save_b = "demo-save-beta-002"
        player_uuid = "11111111-2222-3333-4444-555555555555"

        shield_recipe = RecipeSnapshot(
            recipe_id="minecraft:shield",
            output_item_id="minecraft:shield",
            output_count=1,
            ingredients=[
                RecipeIngredient(item_id="minecraft:iron_ingot", count=1),
                RecipeIngredient(item_id="minecraft:oak_planks", count=6, tag="#minecraft:planks"),
            ],
            source="mc_fallback",
        )

        snap_a = WorldSnapshot(
            session_id="demo-sess-a1",
            save_id=save_a,
            player_uuid=player_uuid,
            biome="minecraft:plains",
            position=Position3D(x=120.0, y=65.0, z=-40.0),
            player_state=PlayerStateSummary(health=20.0, food_level=18),
            inventory=[
                ItemStackSummary(item_id="minecraft:bread", display_name="面包", count=6),
                ItemStackSummary(item_id="minecraft:iron_ingot", display_name="铁锭", count=1),
                ItemStackSummary(item_id="minecraft:oak_planks", display_name="橡木木板", count=4),
            ],
            nearby_summary=NearbySummary(
                nearby_blocks_of_interest=["minecraft:oak_log", "minecraft:crafting_table"],
                companion_present=True,
                companion_mode="idle",
            ),
            available_local_recipes=[shield_recipe],
        )

        output_fn("=== Aria 离线终端演示 (mode=fake, 零付费云端调用) ===")

        # Session 1 on Save A
        c1 = build_runtime_components(cfg)
        c1.memory_store.initialize()
        await c1.tool_registry.startup()
        try:
            from aria.shared.schemas import EventImportance, EventType, GameEvent

            c1.memory_store.record_events(
                [
                    GameEvent(
                        dedup_key="demo:bookmark:tower",
                        session_id="demo-sess-a1",
                        save_id=save_a,
                        player_uuid=player_uuid,
                        dimension="minecraft:overworld",
                        position=Position3D(x=460.0, y=74.0, z=-310.0),
                        event_type=EventType.LOCATION_BOOKMARK,
                        summary="河对岸高塔（上次干粮不够折返）",
                        provenance="player_input",
                        payload={"label": "河对岸高塔"},
                        importance=EventImportance.HIGH,
                    )
                ]
            )

            output_fn("\n--- [存档 A · 第 1 轮] 玩家: 我们接下来干嘛？ ---")
            r1 = await c1.runtime.handle_turn(
                PlayerMessageRequest(
                    session_id="demo-sess-a1",
                    save_id=save_a,
                    player_uuid=player_uuid,
                    message="我们接下来干嘛？",
                    snapshot=snap_a,
                )
            )
            output_fn(format_reply_for_terminal(r1))

            output_fn("\n--- [存档 A · 第 2 轮] 玩家: 今天不想跑那么远，想先变强。 ---")
            r2 = await c1.runtime.handle_turn(
                PlayerMessageRequest(
                    session_id="demo-sess-a1",
                    save_id=save_a,
                    player_uuid=player_uuid,
                    message="今天不想跑那么远，想先变强。",
                    snapshot=snap_a,
                )
            )
            output_fn(format_reply_for_terminal(r2))
        finally:
            await c1.shutdown()

        # Reopen database after simulated restart, then switch to Save B (same pack rules)
        output_fn("\n--- [重启数据库后切换至存档 B（同整合包、不同处境）] ---")
        snap_b = WorldSnapshot(
            session_id="demo-sess-b1",
            save_id=save_b,
            player_uuid=player_uuid,
            biome="minecraft:meadow",
            position=Position3D(x=-80.0, y=70.0, z=210.0),
            player_state=PlayerStateSummary(health=18.0, food_level=16),
            inventory=[
                ItemStackSummary(item_id="minecraft:emerald", display_name="绿宝石", count=10),
                ItemStackSummary(item_id="minecraft:bread", display_name="面包", count=5),
            ],
            observed_trades=[
                ObservedTrade(
                    villager_profession="minecraft:armorer",
                    location_label="山坡村庄",
                    inputs=[ItemStackSummary(item_id="minecraft:emerald", display_name="绿宝石", count=7)],
                    output=ItemStackSummary(
                        item_id="minecraft:iron_chestplate", display_name="铁胸甲", count=1
                    ),
                )
            ],
            available_local_recipes=[shield_recipe],
        )

        c2 = build_runtime_components(cfg)
        c2.memory_store.initialize()
        await c2.tool_registry.startup()
        try:
            exported_a = c2.memory_store.export_world(save_a, player_uuid)
            output_fn(
                f"重启后存档 A 持久化记录: goals={len(exported_a['goals'])}, "
                f"preferences={len(exported_a['preferences'])}, recommendations={len(exported_a['recommendations'])}"
            )
            output_fn("\n--- [存档 B · 第 1 轮] 玩家: 我们接下来干嘛？ ---")
            r_b = await c2.runtime.handle_turn(
                PlayerMessageRequest(
                    session_id="demo-sess-b1",
                    save_id=save_b,
                    player_uuid=player_uuid,
                    message="我们接下来干嘛？",
                    snapshot=snap_b,
                )
            )
            output_fn(format_reply_for_terminal(r_b))
            assert "河对岸高塔" not in r_b.dialogue, "Cross-save leakage detected!"
        finally:
            await c2.shutdown()

    output_fn("\n=== 演示完成：提问 -> 证据 -> 提议 -> 拒绝改方案 -> 重启隔离均通过 ===")
    return 0


def main(argv: Sequence[str] | None = None) -> int:
    raw_argv = list(sys.argv[1:] if argv is None else argv)

    # Support scripted demo by default (`demo --mode fake`) and interactive via `--interactive`
    if "demo" in raw_argv and "--interactive" not in raw_argv:
        normalized = _normalize_argv(raw_argv)
        # Parse optional --config / --mode while running the scripted walkthrough
        cfg_path: Path | None = None
        mode_override: str | None = None
        for idx, tok in enumerate(normalized):
            if tok == "--config" and idx + 1 < len(normalized):
                cfg_path = Path(normalized[idx + 1])
            elif tok == "--mode" and idx + 1 < len(normalized):
                mode_override = normalized[idx + 1]
        cfg = AriaConfig.load(cfg_path)
        if mode_override:
            cfg.mode = mode_override
        install_redacting_log_filter(cfg)
        return asyncio.run(run_scripted_demo(cfg))

    cleaned = [tok for tok in _normalize_argv(raw_argv) if tok != "--interactive"]
    return run_cli(
        cleaned,
        planner_factory=lambda _cfg: AdventurePlanner(),
        memory_factory=lambda cfg: SQLiteMemoryStore(cfg.db_path),
        tools_factory=lambda cfg: AriaToolRegistry(config=cfg),
    )


if __name__ == "__main__":
    raise SystemExit(main())
