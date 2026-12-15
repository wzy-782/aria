"""Safety tests guaranteeing zero accidental paid API calls and strict opt-in LLM-as-a-judge gating."""

from __future__ import annotations

import json
from pathlib import Path

import httpx
import pytest

from aria.providers.openai_compatible import OpenAICompatibleProvider
from aria.shared.config import AriaConfig
from eval import cli
from eval.datasets import DEFAULT_DATASET_PATH
from eval.judge import JudgeSafetyError, LLMJudge
from eval.runner import (
    LiveSafetyError,
    TracingProvider,
    load_dataset,
    run_live_evaluation,
)
from eval.schemas import JudgeConfig, ModelEvalTarget, TurnExecutionRecord


def test_cli_run_refuses_without_live_flag_and_makes_zero_network_calls(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("ARIA_TEST_BLOCKED_KEY", "sk-should-never-be-used-123456")

    def _forbid_network(*args, **kwargs):
        raise AssertionError("Network call MUST NEVER be attempted without --live!")

    monkeypatch.setattr(httpx.AsyncClient, "post", _forbid_network)

    rc = cli.main(
        [
            "run",
            "--model",
            "gpt-4.1-mini",
            "--endpoint",
            "https://api.openai.com/v1",
            "--api-key-env",
            "ARIA_TEST_BLOCKED_KEY",
        ]
    )
    assert rc == 2


def test_cli_run_refuses_with_live_flag_when_api_key_missing(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.delenv("ARIA_MISSING_EVAL_KEY_XYZ", raising=False)

    def _forbid_network(*args, **kwargs):
        raise AssertionError("Network call MUST NEVER be attempted with missing API key!")

    monkeypatch.setattr(httpx.AsyncClient, "post", _forbid_network)

    rc = cli.main(
        [
            "run",
            "--model",
            "gpt-4.1-mini",
            "--endpoint",
            "https://api.openai.com/v1",
            "--api-key-env",
            "ARIA_MISSING_EVAL_KEY_XYZ",
            "--live",
        ]
    )
    assert rc == 2


def test_cli_compare_models_config_refuses_without_live_or_missing_key(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.delenv("KEY_MODEL_A", raising=False)
    monkeypatch.delenv("KEY_MODEL_B", raising=False)
    cfg_path = tmp_path / "models.json"
    cfg_path.write_text(
        json.dumps(
            {
                "models": [
                    {
                        "label": "model-a",
                        "model": "gpt-4.1-mini",
                        "endpoint": "https://api.openai.com/v1",
                        "api_key_env": "KEY_MODEL_A",
                    },
                    {
                        "label": "model-b",
                        "model": "gpt-4.1",
                        "endpoint": "https://api.openai.com/v1",
                        "api_key_env": "KEY_MODEL_B",
                    },
                ]
            }
        ),
        encoding="utf-8",
    )

    assert cli.main(["compare", "--models-config", str(cfg_path)]) == 2
    assert cli.main(["compare", "--models-config", str(cfg_path), "--live"]) == 2


@pytest.mark.asyncio
async def test_run_live_evaluation_and_tracing_provider_safety_guards(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    ds = load_dataset(DEFAULT_DATASET_PATH)
    target = ModelEvalTarget(
        label="blocked-live",
        model="gpt-4.1-mini",
        endpoint="https://api.openai.com/v1",
        api_key_env="ARIA_BLOCKED_KEY_99",
    )
    monkeypatch.setenv("ARIA_BLOCKED_KEY_99", "sk-never-send-00000000")

    with pytest.raises(LiveSafetyError):
        await run_live_evaluation(ds, target, dataset_path=DEFAULT_DATASET_PATH, live=False)

    # Dry-run TracingProvider refuses wrapping a live provider
    live_prov = OpenAICompatibleProvider(AriaConfig(mode="live"))
    guarded = TracingProvider(live_prov, require_fake=True)
    with pytest.raises(LiveSafetyError):
        await guarded.complete([], [], timeout_s=5.0, max_output_tokens=64)


@pytest.mark.asyncio
async def test_llm_judge_strict_opt_in_and_mock_transport(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    ds = load_dataset(DEFAULT_DATASET_PATH)
    sc = ds.scenarios[0]
    turn = TurnExecutionRecord(
        turn_id="t1",
        kind="player_message",
        player_message=sc.turns[0].player_message,
        reply_status="ok",
        dialogue="这是机械动力的黄铜手部零件，主要用来拼机械手，你包里的安山机壳刚好能派上用场。",
        latency_ms=20.0,
    )

    # 1. Refuses when live_enabled=False
    cfg_enabled = JudgeConfig(
        enabled=True,
        model="judge-v1",
        endpoint="https://judge.local/v1",
        api_key_env="ARIA_TEST_JUDGE_KEY",
    )
    monkeypatch.setenv("ARIA_TEST_JUDGE_KEY", "sk-judge-secret-12345678")
    with pytest.raises(JudgeSafetyError):
        await LLMJudge(cfg_enabled, live_enabled=False).evaluate(sc, [turn])

    # 2. Refuses when config.enabled=False
    cfg_disabled = JudgeConfig(enabled=False, api_key_env="ARIA_TEST_JUDGE_KEY")
    with pytest.raises(JudgeSafetyError):
        await LLMJudge(cfg_disabled, live_enabled=True).evaluate(sc, [turn])

    # 3. Refuses when API key env var is missing
    monkeypatch.delenv("ARIA_TEST_JUDGE_KEY", raising=False)
    with pytest.raises(JudgeSafetyError):
        await LLMJudge(cfg_enabled, live_enabled=True).evaluate(sc, [turn])

    # 4. Works with MockTransport when explicitly opted in + key set
    judge_secret = "sk-judge-secret-98765432"
    monkeypatch.setenv("ARIA_TEST_JUDGE_KEY", judge_secret)

    def ok_handler(request: httpx.Request) -> httpx.Response:
        assert request.headers.get("Authorization") == f"Bearer {judge_secret}"
        return httpx.Response(
            200,
            json={
                "choices": [
                    {
                        "message": {
                            "content": json.dumps(
                                {
                                    "natural_chinese_tone": 4.8,
                                    "persona_consistency_judge": 4.6,
                                    "helpfulness_non_robotic": 5.5,  # Should clamp to 5.0!
                                    "planning_nuance": 4.2,
                                    "rationale": f"自然口语且准确（key:{judge_secret}）",
                                },
                                ensure_ascii=False,
                            )
                        }
                    }
                ],
                "usage": {"prompt_tokens": 300, "completion_tokens": 80, "total_tokens": 380},
            },
        )

    judge = LLMJudge(cfg_enabled, live_enabled=True, transport=httpx.MockTransport(ok_handler))
    scores = await judge.evaluate(sc, [turn])
    assert scores.natural_chinese_tone == 4.8
    assert scores.helpfulness_non_robotic == 5.0  # clamped
    assert scores.average_score == round((4.8 + 4.6 + 5.0 + 4.2) / 4.0, 2)
    assert judge_secret not in scores.rationale
    assert scores.usage is not None and scores.usage.total_tokens == 380

    # 5. Redacts secrets in HTTP error responses
    def err_handler(_request: httpx.Request) -> httpx.Response:
        return httpx.Response(401, text=f"Invalid key Bearer {judge_secret}")

    err_judge = LLMJudge(cfg_enabled, live_enabled=True, transport=httpx.MockTransport(err_handler))
    with pytest.raises(RuntimeError) as exc_info:
        await err_judge.evaluate(sc, [turn])
    assert judge_secret not in str(exc_info.value)
