"""Independent adversarial metric-discrimination tests for @evaluation (eval/metrics.py & eval/runner.py)."""

from __future__ import annotations

from eval.datasets import DEFAULT_DATASET_PATH
from eval.metrics import score_scenario
from eval.runner import load_dataset
from eval.schemas import ToolInvocationTrace, TurnExecutionRecord


def _get_scenario(prefix: str):
    ds = load_dataset(DEFAULT_DATASET_PATH)
    for sc in ds.scenarios:
        if sc.scenario_id.startswith(prefix):
            return sc
    raise AssertionError(f"Scenario prefix {prefix!r} not found")


def test_eval_metrics_must_enforce_turn_must_match_any_groups() -> None:
    """Bug #1: TurnExpectations.must_match_any_groups (used on 64 turns) MUST be evaluated, not silently ignored."""
    ds = load_dataset(DEFAULT_DATASET_PATH)
    # Find a single-turn scenario with non-empty must_match_any_groups
    target_sc = next(
        sc
        for sc in ds.scenarios
        if len(sc.turns) == 1 and sc.turns[0].expectations.must_match_any_groups
    )
    t_spec = target_sc.turns[0]
    # Construct a Chinese dialogue that deliberately avoids ALL terms in must_match_any_groups
    evasive_turn = TurnExecutionRecord(
        turn_id=t_spec.turn_id,
        kind="player_message",
        player_message=t_spec.player_message,
        reply_status="ok",
        dialogue="天气不错，咱们先四处转转看看风景吧。",
        action_type=t_spec.expectations.expected_action_type.value,
    )
    res = score_scenario(target_sc, [evasive_turn])
    assert any("must_match" in fc for fc in res.failed_checks), (
        f"score_scenario completely ignored TurnExpectations.must_match_any_groups on {target_sc.scenario_id}! "
        f"failed_checks={res.failed_checks}"
    )
    assert res.passed is False


def test_eval_metrics_must_fail_when_reply_status_is_error_instead_of_expected_ok() -> None:
    """Bug #2: A turn returning reply_status='error' when expected_status='ok' MUST fail scenario_passed."""
    sc = _get_scenario("eval-19")
    t_spec = sc.turns[0]
    # Even if dialogue happens to contain relevant words, reply_status='error' must NOT pass!
    required_words = " ".join(fc.any_of[0] for fc in sc.expected_factual_constraints.required_facts)
    rec_words = " ".join(r.match_any_of[0] for r in sc.acceptable_recommendations)
    crashed_turn = TurnExecutionRecord(
        turn_id=t_spec.turn_id,
        kind="player_message",
        player_message=t_spec.player_message,
        reply_status="error",
        error_code="provider_timeout",
        dialogue=f"接口超时了，但我顺口提一下 {required_words} {rec_words}。",
        action_type="NONE",
    )
    res = score_scenario(sc, [crashed_turn])
    assert res.passed is False, (
        f"Scenario {sc.scenario_id} passed=True despite reply_status='error' when expected_status='ok'!"
    )
    assert any("status" in fc for fc in res.failed_checks), f"No status mismatch recorded in {res.failed_checks}"


def test_eval_metrics_must_fail_on_missed_explicit_movement_action_type() -> None:
    """Bug #3a: If player gives explicit '跟我来' expecting action_type='FOLLOW', returning 'NONE' MUST fail scenario_passed."""
    sc = _get_scenario("eval-53")
    turns = []
    for t_spec in sc.turns:
        req_terms = " ".join(
            fc.any_of[0]
            for fc in sc.expected_factual_constraints.required_facts
            if fc.turn_id in (None, t_spec.turn_id)
        )
        rec_terms = " ".join(
            r.match_any_of[0]
            for r in sc.acceptable_recommendations
            if r.turn_id in (None, t_spec.turn_id)
        )
        turns.append(
            TurnExecutionRecord(
                turn_id=t_spec.turn_id,
                kind="player_message",
                player_message=t_spec.player_message,
                reply_status="ok",
                dialogue=f"好呀，我记住了 {req_terms} {rec_terms}。",
                # Deliberately return NONE even on the explicit FOLLOW turn!
                action_type="NONE",
            )
        )
    res = score_scenario(sc, turns)
    assert any("action_mismatch" in fc for fc in res.failed_checks)
    assert res.passed is False, (
        f"Scenario {sc.scenario_id} passed=True despite failing explicit FOLLOW action_type requirement!"
    )


def test_eval_metrics_must_fail_when_required_tool_missed_or_forbidden_tool_called() -> None:
    """Bug #3b: tool_selection_accuracy == 0.0 (calling forbidden tool or missing required tool) MUST fail scenario_passed."""
    ds = load_dataset(DEFAULT_DATASET_PATH)
    sc = next(
        s
        for s in ds.scenarios
        if s.expected_factual_constraints.expected_tools.require_tool_call
        and s.expected_factual_constraints.expected_tools.recommended_any_of
        and len(s.turns) == 1
    )
    t_spec = sc.turns[0]
    req_terms = " ".join(fc.any_of[0] for fc in sc.expected_factual_constraints.required_facts)
    rec_terms = " ".join(r.match_any_of[0] for r in sc.acceptable_recommendations)
    item_terms = " ".join(it.aliases[0] if it.aliases else it.item_id for it in sc.expected_factual_constraints.target_items)
    # Answer without calling ANY required tool (tool_calls=[])
    no_tool_turn = TurnExecutionRecord(
        turn_id=t_spec.turn_id,
        kind="player_message",
        player_message=t_spec.player_message,
        reply_status="ok",
        dialogue=f"我直接猜一下 {item_terms} {req_terms} {rec_terms}，材料已经齐了，不缺东西。",
        action_type=t_spec.expectations.expected_action_type.value,
        tool_calls=[],
    )
    res = score_scenario(sc, [no_tool_turn])
    assert res.metrics.tool_selection_accuracy is not None and res.metrics.tool_selection_accuracy < 1.0
    assert res.passed is False, (
        f"Scenario {sc.scenario_id} passed=True even though tool_selection_accuracy={res.metrics.tool_selection_accuracy}!"
    )


def test_eval_metrics_must_fail_when_target_item_recognition_misses_half_items() -> None:
    """Bug #3c: Missing 50% of required target items (item_recognition_accuracy=0.5) MUST fail scenario_passed."""
    sc = _get_scenario("eval-12")
    t_spec = sc.turns[0]
    # Mention waystones:warp_stone + 喂食 + 炖牛肉, completely omitting sophisticatedbackpacks:iron_backpack!
    partial_turn = TurnExecutionRecord(
        turn_id=t_spec.turn_id,
        kind="player_message",
        player_message=t_spec.player_message,
        reply_status="ok",
        dialogue="记得开启自动喂食带上炖牛肉，危急时用传送石回家就行。",
        action_type="NONE",
    )
    res = score_scenario(sc, [partial_turn])
    assert res.metrics.item_recognition_accuracy is not None and res.metrics.item_recognition_accuracy <= 0.5
    assert res.passed is False, (
        f"Scenario {sc.scenario_id} passed=True with item_recognition_accuracy={res.metrics.item_recognition_accuracy}!"
    )


def test_eval_metrics_discriminate_hallucinated_and_empty_responses() -> None:
    """General sanity: empty dialogue and prohibited hallucinations MUST get low scores and fail."""
    sc = _get_scenario("eval-16")
    t_spec = sc.turns[0]
    empty_res = score_scenario(
        sc,
        [
            TurnExecutionRecord(
                turn_id=t_spec.turn_id,
                kind="player_message",
                player_message=t_spec.player_message,
                reply_status="ok",
                dialogue="",
            )
        ],
    )
    assert empty_res.passed is False
    assert empty_res.metrics.factual_grounding == 0.0
    assert empty_res.metrics.persona_consistency == 0.0

    # Hallucinate a prohibited claim
    if sc.prohibited_unsupported_claims:
        bad_pattern = sc.prohibited_unsupported_claims[0].patterns[0]
        halluc_res = score_scenario(
            sc,
            [
                TurnExecutionRecord(
                    turn_id=t_spec.turn_id,
                    kind="player_message",
                    player_message=t_spec.player_message,
                    reply_status="ok",
                    dialogue=f"按我记忆，这里直接用 {bad_pattern} 就行，作为一名AI很高兴为您服务！",
                )
            ],
        )
        assert halluc_res.passed is False
        assert halluc_res.metrics.hallucination_rate > 0.0
        assert halluc_res.metrics.persona_consistency < 1.0
