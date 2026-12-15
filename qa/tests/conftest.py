"""Shared pytest fixtures for QA black-box suites."""

from __future__ import annotations

import pytest

from qa.fixtures.synthetic_worlds import PackRules, WorldFixtureFactory, load_pack_rules


@pytest.fixture(scope="session")
def pack_rules() -> PackRules:
    return load_pack_rules()


@pytest.fixture()
def world_factory(pack_rules: PackRules) -> WorldFixtureFactory:
    return WorldFixtureFactory(seed=20261215, pack_rules=pack_rules)
