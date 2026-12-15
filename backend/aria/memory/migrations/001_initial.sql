-- Aria Memory Store Migration 001: Initial world-scoped schema
-- Strictly scoped by (save_id, player_uuid) across every domain table.

CREATE TABLE IF NOT EXISTS schema_migrations (
    version TEXT PRIMARY KEY,
    applied_at_ms INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS episodes (
    episode_id TEXT PRIMARY KEY,
    save_id TEXT NOT NULL,
    player_uuid TEXT NOT NULL,
    session_id TEXT NOT NULL,
    event_type TEXT NOT NULL,
    dedup_key TEXT NOT NULL,
    summary TEXT NOT NULL,
    provenance TEXT NOT NULL,
    dimension TEXT NOT NULL,
    pos_x REAL,
    pos_y REAL,
    pos_z REAL,
    importance REAL NOT NULL DEFAULT 0.5,
    occurrence_count INTEGER NOT NULL DEFAULT 1,
    first_seen_ms INTEGER NOT NULL,
    last_seen_ms INTEGER NOT NULL,
    metadata_json TEXT NOT NULL DEFAULT '{}'
);

CREATE INDEX IF NOT EXISTS idx_episodes_scope_time
    ON episodes (save_id, player_uuid, last_seen_ms DESC);

CREATE INDEX IF NOT EXISTS idx_episodes_scope_type
    ON episodes (save_id, player_uuid, event_type, last_seen_ms DESC);

CREATE TABLE IF NOT EXISTS facts (
    save_id TEXT NOT NULL,
    player_uuid TEXT NOT NULL,
    fact_key TEXT NOT NULL,
    fact_id TEXT NOT NULL,
    category TEXT NOT NULL,
    summary TEXT NOT NULL,
    provenance TEXT NOT NULL,
    verified INTEGER NOT NULL DEFAULT 1,
    active INTEGER NOT NULL DEFAULT 1,
    invalidated_reason TEXT,
    importance REAL NOT NULL DEFAULT 0.5,
    observed_at_ms INTEGER NOT NULL,
    updated_at_ms INTEGER NOT NULL,
    metadata_json TEXT NOT NULL DEFAULT '{}',
    PRIMARY KEY (save_id, player_uuid, fact_key)
);

CREATE INDEX IF NOT EXISTS idx_facts_scope_active
    ON facts (save_id, player_uuid, active, updated_at_ms DESC);

CREATE INDEX IF NOT EXISTS idx_facts_scope_category
    ON facts (save_id, player_uuid, category, active);

CREATE TABLE IF NOT EXISTS preferences (
    save_id TEXT NOT NULL,
    player_uuid TEXT NOT NULL,
    pref_key TEXT NOT NULL,
    pref_id TEXT NOT NULL,
    pref_value TEXT NOT NULL,
    provenance TEXT NOT NULL,
    active INTEGER NOT NULL DEFAULT 1,
    created_at_ms INTEGER NOT NULL,
    updated_at_ms INTEGER NOT NULL,
    metadata_json TEXT NOT NULL DEFAULT '{}',
    PRIMARY KEY (save_id, player_uuid, pref_key)
);

CREATE INDEX IF NOT EXISTS idx_preferences_scope_active
    ON preferences (save_id, player_uuid, active, updated_at_ms DESC);

CREATE TABLE IF NOT EXISTS goals (
    save_id TEXT NOT NULL,
    player_uuid TEXT NOT NULL,
    goal_id TEXT NOT NULL,
    title TEXT NOT NULL,
    status TEXT NOT NULL,
    reason TEXT NOT NULL DEFAULT '',
    constraints_json TEXT NOT NULL DEFAULT '[]',
    evidence_ids_json TEXT NOT NULL DEFAULT '[]',
    created_at_ms INTEGER NOT NULL,
    updated_at_ms INTEGER NOT NULL,
    metadata_json TEXT NOT NULL DEFAULT '{}',
    PRIMARY KEY (save_id, player_uuid, goal_id)
);

CREATE INDEX IF NOT EXISTS idx_goals_scope_status
    ON goals (save_id, player_uuid, status, updated_at_ms DESC);

CREATE TABLE IF NOT EXISTS recommendations (
    rec_id TEXT PRIMARY KEY,
    save_id TEXT NOT NULL,
    player_uuid TEXT NOT NULL,
    request_id TEXT NOT NULL,
    summary TEXT NOT NULL,
    evidence_ids_json TEXT NOT NULL DEFAULT '[]',
    missing_facts_json TEXT NOT NULL DEFAULT '[]',
    reconsider_when_json TEXT NOT NULL DEFAULT '[]',
    created_at_ms INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_recommendations_scope_time
    ON recommendations (save_id, player_uuid, created_at_ms DESC);

CREATE TABLE IF NOT EXISTS event_dedup (
    save_id TEXT NOT NULL,
    player_uuid TEXT NOT NULL,
    dedup_key TEXT NOT NULL,
    episode_id TEXT NOT NULL,
    event_type TEXT NOT NULL,
    first_seen_ms INTEGER NOT NULL,
    last_seen_ms INTEGER NOT NULL,
    hit_count INTEGER NOT NULL DEFAULT 1,
    PRIMARY KEY (save_id, player_uuid, dedup_key)
);

CREATE INDEX IF NOT EXISTS idx_event_dedup_scope_time
    ON event_dedup (save_id, player_uuid, last_seen_ms DESC);

CREATE TABLE IF NOT EXISTS player_settings (
    save_id TEXT NOT NULL,
    player_uuid TEXT NOT NULL,
    silent_mode INTEGER NOT NULL DEFAULT 0,
    last_initiative_ms INTEGER NOT NULL DEFAULT 0,
    last_session_id TEXT NOT NULL DEFAULT '',
    session_initiative_calls INTEGER NOT NULL DEFAULT 0,
    initiative_seen_keys_json TEXT NOT NULL DEFAULT '[]',
    updated_at_ms INTEGER NOT NULL,
    PRIMARY KEY (save_id, player_uuid)
);
