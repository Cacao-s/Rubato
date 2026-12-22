-- Rubato 001_init（Phase 1）。user_version 由 SQLDelight 設為 1。
-- 每次開資料庫時另外下 PRAGMA foreign_keys = ON。

CREATE TABLE game (
  id                 TEXT    NOT NULL PRIMARY KEY,
  song_uri           TEXT,
  song_source        TEXT    CHECK (song_source IN ('media_store', 'document', 'asset')),
  song_title         TEXT,
  song_artist        TEXT,
  song_file_name     TEXT,
  song_duration_ms   INTEGER NOT NULL CHECK (song_duration_ms > 0),
  range_start_ms     INTEGER NOT NULL CHECK (range_start_ms >= 0),
  range_end_ms       INTEGER NOT NULL,
  chart_json         TEXT    NOT NULL,
  chart_rev          INTEGER NOT NULL DEFAULT 1 CHECK (chart_rev >= 1),
  difficulty         INTEGER NOT NULL CHECK (difficulty BETWEEN 1 AND 100),
  tap_count          INTEGER NOT NULL CHECK (tap_count >= 0),
  hold_count         INTEGER NOT NULL CHECK (hold_count >= 0),
  line_count         INTEGER NOT NULL CHECK (line_count >= 0),
  max_simul          INTEGER NOT NULL CHECK (max_simul BETWEEN 1 AND 10),
  derived_version    INTEGER NOT NULL,
  created_at         INTEGER NOT NULL,
  last_played_at     INTEGER,
  CHECK (range_end_ms > range_start_ms),
  CHECK ((song_uri IS NULL) = (song_source IS NULL)),
  CHECK (tap_count + hold_count + line_count >= 1)
);
CREATE INDEX game_song_uri ON game (song_uri);

CREATE TABLE best_record (
  game_id          TEXT    NOT NULL PRIMARY KEY REFERENCES game (id) ON DELETE CASCADE,
  score            INTEGER NOT NULL CHECK (score BETWEEN 0 AND 1000000),
  rank             TEXT    NOT NULL CHECK (rank IN ('s_plus', 's', 'a_plus', 'a', 'b_plus', 'b', 'c_plus', 'c')),
  max_combo        INTEGER NOT NULL CHECK (max_combo >= 0),
  score_chart_rev  INTEGER NOT NULL CHECK (score_chart_rev >= 1)
);

CREATE TABLE edit_draft (
  game_id          TEXT    NOT NULL PRIMARY KEY REFERENCES game (id) ON DELETE CASCADE,
  base_chart_rev   INTEGER NOT NULL,
  range_start_ms   INTEGER NOT NULL CHECK (range_start_ms >= 0),
  range_end_ms     INTEGER NOT NULL,
  chart_json       TEXT    NOT NULL,
  saved_at         INTEGER NOT NULL,
  CHECK (range_end_ms > range_start_ms)
);

CREATE TABLE settings (
  id                   INTEGER NOT NULL PRIMARY KEY CHECK (id = 1),
  language             TEXT    NOT NULL DEFAULT 'system' CHECK (language IN ('system', 'zh-Hant', 'en')),
  theme_id             TEXT,
  hit_sound            INTEGER NOT NULL DEFAULT 1 CHECK (hit_sound IN (0, 1)),
  hit_sound_bluetooth  INTEGER NOT NULL DEFAULT 0 CHECK (hit_sound_bluetooth IN (0, 1)),
  ui_sound             INTEGER NOT NULL DEFAULT 1 CHECK (ui_sound IN (0, 1))
);
INSERT INTO settings (id) VALUES (1);

CREATE TABLE backup_meta (
  id                    INTEGER NOT NULL PRIMARY KEY CHECK (id = 1),
  exported_at           INTEGER,
  exported_app_version  TEXT
);
INSERT INTO backup_meta (id) VALUES (1);
