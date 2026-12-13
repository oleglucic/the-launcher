CREATE TABLE IF NOT EXISTS reports (
  id        INTEGER PRIMARY KEY AUTOINCREMENT,
  received  TEXT    NOT NULL,          -- server time (UTC)
  kind      TEXT    NOT NULL,          -- 'crash' | 'summary'
  install   TEXT    NOT NULL,          -- random per-TV id, not linked to any person
  app       TEXT,                      -- app version
  device    TEXT,                      -- manufacturer + model
  android   INTEGER,                   -- API level
  language  TEXT,
  title     TEXT,                      -- crash type, or the summary's day
  body      TEXT    NOT NULL           -- JSON: crash message + frames, or the day's counters
);
CREATE INDEX IF NOT EXISTS reports_received ON reports (received);
CREATE INDEX IF NOT EXISTS reports_kind ON reports (kind, received);
