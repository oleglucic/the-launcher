-- What the server knows: a random address, a hash of the proof, and a locked setup it can't open.
-- No names, no e-mails, no IP addresses.
CREATE TABLE IF NOT EXISTS setups (
  address TEXT PRIMARY KEY,          -- 32 hex signs, made from the id on the TV
  proof   TEXT NOT NULL,             -- SHA-256 of the proof, never the proof itself
  version INTEGER NOT NULL,
  body    TEXT NOT NULL,             -- locked on the TV
  moved   TEXT,                      -- JSON: per TV a message only that TV can open; the setup lives elsewhere now
  used    TEXT NOT NULL              -- the day somebody last asked for it
) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS setups_used ON setups (used);

CREATE TABLE IF NOT EXISTS codes (
  lookup  TEXT PRIMARY KEY,          -- made from the code; the code can't be read from it
  address TEXT NOT NULL,             -- whose it is: one code at a time
  sealed  TEXT,                      -- the id, locked with the code. NULL: used
  until   INTEGER NOT NULL           -- unix seconds
) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS codes_address ON codes (address);
