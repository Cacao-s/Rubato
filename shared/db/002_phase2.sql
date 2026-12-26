-- Rubato 002_phase2: line speed, a best record per speed, every finished game, an own background, song alignment.

ALTER TABLE game ADD COLUMN speed INTEGER;
ALTER TABLE game ADD COLUMN song_print TEXT;

CREATE TABLE settings_with_play (
  id                   INTEGER NOT NULL PRIMARY KEY CHECK (id = 1),
  language             TEXT    NOT NULL DEFAULT 'system' CHECK (language IN ('system', 'zh-Hant', 'en')),
  theme_id             TEXT,
  hit_sound            INTEGER NOT NULL DEFAULT 1 CHECK (hit_sound IN (0, 1)),
  hit_sound_bluetooth  INTEGER NOT NULL DEFAULT 0 CHECK (hit_sound_bluetooth IN (0, 1)),
  ui_sound             INTEGER NOT NULL DEFAULT 1 CHECK (ui_sound IN (0, 1)),
  speed                INTEGER NOT NULL DEFAULT 100 CHECK (speed IN (100, 150, 200)),
  haptic               INTEGER NOT NULL DEFAULT 1 CHECK (haptic IN (0, 1)),
  background_on        INTEGER NOT NULL DEFAULT 0 CHECK (background_on IN (0, 1)),
  background_dim       INTEGER NOT NULL DEFAULT 60 CHECK (background_dim BETWEEN 0 AND 100),
  background_blur      INTEGER NOT NULL DEFAULT 20 CHECK (background_blur BETWEEN 0 AND 100)
);
INSERT INTO settings_with_play (id, language, theme_id, hit_sound, hit_sound_bluetooth, ui_sound)
  SELECT id, language, theme_id, hit_sound, hit_sound_bluetooth, ui_sound FROM settings;
DROP TABLE settings;
ALTER TABLE settings_with_play RENAME TO settings;

CREATE TABLE background_image (
  id    INTEGER NOT NULL PRIMARY KEY CHECK (id = 1),
  jpeg  BLOB    NOT NULL
);

CREATE TABLE best_record_by_speed (
  game_id          TEXT    NOT NULL REFERENCES game (id) ON DELETE CASCADE,
  speed            INTEGER NOT NULL CHECK (speed IN (100, 150, 200)),
  score            INTEGER NOT NULL CHECK (score BETWEEN 0 AND 1000000),
  rank             TEXT    NOT NULL CHECK (rank IN ('s_plus', 's', 'a_plus', 'a', 'b_plus', 'b', 'c_plus', 'c')),
  max_combo        INTEGER NOT NULL CHECK (max_combo >= 0),
  score_chart_rev  INTEGER NOT NULL CHECK (score_chart_rev >= 1),
  PRIMARY KEY (game_id, speed)
);
INSERT INTO best_record_by_speed (game_id, speed, score, rank, max_combo, score_chart_rev)
  SELECT game_id, 100, score, rank, max_combo, score_chart_rev FROM best_record;
DROP TABLE best_record;
ALTER TABLE best_record_by_speed RENAME TO best_record;

CREATE TABLE play_record (
  id         TEXT    NOT NULL PRIMARY KEY,
  game_id    TEXT    NOT NULL REFERENCES game (id) ON DELETE CASCADE,
  played_at  INTEGER NOT NULL,
  chart_rev  INTEGER NOT NULL CHECK (chart_rev >= 1),
  speed      INTEGER NOT NULL CHECK (speed IN (100, 150, 200)),
  score      INTEGER NOT NULL CHECK (score BETWEEN 0 AND 1000000),
  rank       TEXT    NOT NULL CHECK (rank IN ('s_plus', 's', 'a_plus', 'a', 'b_plus', 'b', 'c_plus', 'c')),
  max_combo  INTEGER NOT NULL CHECK (max_combo >= 0),
  perfect    INTEGER NOT NULL CHECK (perfect >= 0),
  great      INTEGER NOT NULL CHECK (great >= 0),
  good       INTEGER NOT NULL CHECK (good >= 0),
  miss       INTEGER NOT NULL CHECK (miss >= 0)
);
CREATE INDEX play_record_game ON play_record (game_id, played_at);
CREATE INDEX play_record_time ON play_record (played_at);
