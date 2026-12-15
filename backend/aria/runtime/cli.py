"""Headless CLI entry callable by Lead's backend/aria/main.py (serve / smoke / demo)."""

from __future__ import annotations

import argparse
import asyncio
import inspect
import json
from pathlib import Path
from typing import Callable, Sequence

from aria.providers import create_provider
from aria.runtime.app import create_app
from aria.runtime.loop import ConversationRuntime
from aria.runtime.service import install_redacting_log_filter, run_server
from aria.shared.config import AriaConfig
from aria.shared.ports import MemoryStorePort, PlannerPort, ProviderPort, ToolRegistryPort
from aria.shared.schemas import (
    AllowedActionType,
    CompanionReplyResponse,
    MemoryResetRequest,
    MemoryScopeRequest,
    PlayerMessageRequest,
    ReplyStatus,
    WorldSnapshot,
    new_id,
)


def load_turn_request_from_fixture(fixture_path: Path) -> PlayerMessageRequest:
    """Load a PlayerMessageRequest from a contract fixture or standalone JSON file."""
    raw = json.loads(fixture_path.read_text(encoding="utf-8"))
    req_data = raw["request"] if isinstance(raw, dict) and "request" in raw else raw
    return PlayerMessageRequest.model_validate(req_data)


def format_reply_for_terminal(reply: CompanionReplyResponse) -> str:
    """Render a CompanionReplyResponse for terminal display with visible mode indicator."""
    mode_badge = "LIVE 云端" if reply.mode.value == "live" else f"{reply.mode.value.upper()} 模拟"
    lines = [f"[{reply.speaker} | mode={mode_badge} | status={reply.status.value}]"]
    if reply.dialogue:
        lines.append(reply.dialogue)
    if reply.overhead_bubble:
        lines.append(f"  气泡: {reply.overhead_bubble}")
    if reply.action.type != AllowedActionType.NONE:
        lines.append(f"  动作: {reply.action.type.value} ({reply.action.reason})")
    if reply.proposed_goal_changes:
        for goal in reply.proposed_goal_changes:
            lines.append(f"  目标提议[{goal.target_status.value}]: {goal.title} — {goal.reason}")
    if reply.evidence:
        ev_ids = ", ".join(ev.evidence_id for ev in reply.evidence[:6])
        lines.append(f"  证据({len(reply.evidence)}): {ev_ids}")
    if reply.missing_facts:
        lines.append(f"  未知/待核实: {'; '.join(reply.missing_facts[:4])}")
    if reply.error_code:
        lines.append(f"  错误[{reply.error_code}]: {reply.error_message or ''}")
    if reply.usage is not None:
        if reply.usage.provider_reported:
            lines.append(
                f"  用量: prompt={reply.usage.prompt_tokens}, "
                f"completion={reply.usage.completion_tokens}, "
                f"total={reply.usage.total_tokens}, tool_calls={reply.usage.tool_calls}"
            )
        else:
            lines.append(f"  用量: 模型未上报 token（tool_calls={reply.usage.tool_calls}）")
    return "\n".join(lines)


async def run_fixture_smoke(
    runtime: ConversationRuntime,
    fixture_path: Path,
    *,
    output_fn: Callable[[str], None] = print,
) -> CompanionReplyResponse:
    """Run a single fixture-driven turn through ConversationRuntime and print the result."""
    req = load_turn_request_from_fixture(fixture_path)
    reply = await runtime.handle_turn(req)
    output_fn(f">>> Fixture: {fixture_path}")
    output_fn(f">>> Player: {req.message}")
    output_fn(format_reply_for_terminal(reply))
    return reply


async def run_interactive_demo(
    runtime: ConversationRuntime,
    *,
    save_id: str = "demo-save-001",
    player_uuid: str = "11111111-2222-3333-4444-555555555555",
    session_id: str | None = None,
    initial_snapshot: WorldSnapshot | None = None,
    input_fn: Callable[[str], str] = input,
    output_fn: Callable[[str], None] = print,
) -> int:
    """Interactive terminal loop for headless adventure-planning testing."""
    current_save = save_id
    current_session = session_id or f"cli-{new_id()[:8]}"
    base_snapshot = initial_snapshot or WorldSnapshot(
        session_id=current_session,
        save_id=current_save,
        player_uuid=player_uuid,
    )
    base_snapshot = base_snapshot.model_copy(
        update={
            "session_id": current_session,
            "save_id": current_save,
            "player_uuid": player_uuid,
        }
    )

    output_fn(
        f"Aria 终端演示已启动 (save_id={current_save}, session_id={current_session})。"
        "输入消息开始对话；命令：/detail <问题> /save <新存档ID> /usage /export /reset /mute /unmute /quit"
    )

    while True:
        try:
            raw_line = input_fn("玩家> ")
        except (EOFError, KeyboardInterrupt):
            output_fn("\n已退出 Aria 终端演示。")
            return 0

        text = raw_line.strip()
        if not text:
            continue
        if text in ("/quit", "/exit"):
            output_fn("已退出 Aria 终端演示。")
            return 0
        if text.startswith("/save "):
            new_save = text[6:].strip()
            if not new_save:
                output_fn("用法: /save <new_save_id>")
                continue
            current_save = new_save
            current_session = f"cli-{new_id()[:8]}"
            base_snapshot = base_snapshot.model_copy(
                update={"save_id": current_save, "session_id": current_session}
            )
            output_fn(f"已切换存档: save_id={current_save}, session_id={current_session}")
            continue
        if text == "/usage":
            usage = runtime.get_session_usage(current_session, current_save, player_uuid).to_dict()
            output_fn(f"本会话用量: {json.dumps(usage, ensure_ascii=False)}")
            continue
        if text == "/export":
            exported = runtime.export_memory(
                MemoryScopeRequest(save_id=current_save, player_uuid=player_uuid)
            )
            output_fn(json.dumps(exported, ensure_ascii=False, indent=2))
            continue
        if text == "/reset":
            confirm = input_fn(f"确认清空当前存档 {current_save} 的记忆？请输入相同 save_id 确认: ").strip()
            if confirm != current_save:
                output_fn("已取消清空记忆。")
                continue
            result = runtime.reset_memory(
                MemoryResetRequest(
                    save_id=current_save,
                    player_uuid=player_uuid,
                    confirm=True,
                    confirm_save_id=confirm,
                )
            )
            output_fn(f"已清空记忆: {json.dumps(result, ensure_ascii=False)}")
            continue
        if text == "/mute":
            req = PlayerMessageRequest(
                session_id=current_session,
                save_id=current_save,
                player_uuid=player_uuid,
                message="先别主动说话",
                snapshot=base_snapshot,
                silent_mode=True,
            )
            reply = await runtime.handle_turn(req)
            output_fn(format_reply_for_terminal(reply))
            continue
        if text == "/unmute":
            req = PlayerMessageRequest(
                session_id=current_session,
                save_id=current_save,
                player_uuid=player_uuid,
                message="现在可以正常提醒我了",
                snapshot=base_snapshot,
                silent_mode=False,
            )
            reply = await runtime.handle_turn(req)
            output_fn(format_reply_for_terminal(reply))
            continue

        detail_requested = False
        if text.startswith("/detail "):
            detail_requested = True
            text = text[8:].strip()
            if not text:
                output_fn("用法: /detail <问题>")
                continue

        req = PlayerMessageRequest(
            session_id=current_session,
            save_id=current_save,
            player_uuid=player_uuid,
            message=text,
            snapshot=base_snapshot,
            detail_requested=detail_requested,
        )
        reply = await runtime.handle_turn(req)
        output_fn(format_reply_for_terminal(reply))


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="aria", description="Aria Minecraft companion backend CLI")
    parser.add_argument("--config", type=Path, default=None, help="Path to config.json")
    parser.add_argument("--mode", choices=("live", "fake"), default=None, help="Explicit runtime mode")
    parser.add_argument("--host", type=str, default=None, help="Loopback bind host (default: 127.0.0.1)")
    parser.add_argument("--port", type=int, default=None, help="Bind port (default: 8765)")

    sub = parser.add_subparsers(dest="command", required=True)

    sub.add_parser("serve", help="Start authenticated loopback HTTP backend")

    smoke_p = sub.add_parser("smoke", help="Run fixture-driven smoke test")
    smoke_p.add_argument(
        "--fixture",
        type=Path,
        default=Path("contracts/fixtures/chinese_dialogue_roundtrip.json"),
        help="Path to PlayerMessageRequest fixture JSON",
    )

    demo_p = sub.add_parser("demo", help="Start headless interactive terminal demo")
    demo_p.add_argument("--fixture", type=Path, default=None, help="Optional fixture JSON to seed initial snapshot")
    demo_p.add_argument("--save-id", type=str, default="demo-save-001", help="Initial save_id")
    demo_p.add_argument(
        "--player-uuid",
        type=str,
        default="11111111-2222-3333-4444-555555555555",
        help="Player UUID",
    )
    return parser


async def _run_with_lifecycle(
    memory_store: MemoryStorePort,
    tool_registry: ToolRegistryPort,
    provider: ProviderPort,
    coro_fn: Callable[[], object],
) -> object:
    memory_store.initialize()
    await tool_registry.startup()
    try:
        res = coro_fn()
        if inspect.isawaitable(res):
            return await res
        return res
    finally:
        try:
            await tool_registry.shutdown()
        finally:
            aclose = getattr(provider, "aclose", None)
            if callable(aclose):
                close_res = aclose()
                if inspect.isawaitable(close_res):
                    await close_res
            memory_store.close()


def run_cli(
    argv: Sequence[str] | None = None,
    *,
    planner_factory: Callable[[AriaConfig], PlannerPort],
    memory_factory: Callable[[AriaConfig], MemoryStorePort],
    tools_factory: Callable[[AriaConfig], ToolRegistryPort],
    provider_factory: Callable[[AriaConfig], ProviderPort] = create_provider,
    config_loader: Callable[[Path | None], AriaConfig] = AriaConfig.load,
    input_fn: Callable[[str], str] = input,
    output_fn: Callable[[str], None] = print,
) -> int:
    """Main CLI entry point wired by backend/aria/main.py."""
    parser = build_arg_parser()
    args = parser.parse_args(list(argv) if argv is not None else None)

    config = config_loader(args.config)
    if args.mode is not None:
        config.mode = args.mode
    if args.host is not None:
        config.host = args.host
    if args.port is not None:
        config.port = args.port
    config.validate()
    install_redacting_log_filter(config)

    provider = provider_factory(config)
    planner = planner_factory(config)
    memory_store = memory_factory(config)
    tool_registry = tools_factory(config)

    if args.command == "serve":
        app = create_app(config, provider, planner, memory_store, tool_registry)
        run_server(config, app)
        return 0

    runtime = ConversationRuntime(
        config=config,
        provider=provider,
        planner=planner,
        memory_store=memory_store,
        tool_registry=tool_registry,
    )

    if args.command == "smoke":
        reply = asyncio.run(
            _run_with_lifecycle(
                memory_store,
                tool_registry,
                provider,
                lambda: run_fixture_smoke(runtime, args.fixture, output_fn=output_fn),
            )
        )
        assert isinstance(reply, CompanionReplyResponse)
        return 0 if reply.status in (ReplyStatus.OK, ReplyStatus.DEGRADED) else 1

    if args.command == "demo":
        initial_snap: WorldSnapshot | None = None
        save_id = args.save_id
        player_uuid = args.player_uuid
        if args.fixture is not None:
            fixture_req = load_turn_request_from_fixture(args.fixture)
            initial_snap = fixture_req.snapshot
            save_id = fixture_req.save_id
            player_uuid = fixture_req.player_uuid
        rc = asyncio.run(
            _run_with_lifecycle(
                memory_store,
                tool_registry,
                provider,
                lambda: run_interactive_demo(
                    runtime,
                    save_id=save_id,
                    player_uuid=player_uuid,
                    initial_snapshot=initial_snap,
                    input_fn=input_fn,
                    output_fn=output_fn,
                ),
            )
        )
        return int(rc) if isinstance(rc, int) else 0

    return 2
