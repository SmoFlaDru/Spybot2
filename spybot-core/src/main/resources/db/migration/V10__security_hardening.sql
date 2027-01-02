-- Login links: valid for a limited time, usable once, and stored as a SHA-256 hash. Rows are kept
-- after use or expiry so that an old link can be answered with "expired" instead of nothing.
-- Every link issued before this migration is expired by it.
ALTER TABLE spybot_loginlink ADD COLUMN expires_at TIMESTAMPTZ;
ALTER TABLE spybot_loginlink ADD COLUMN used_at TIMESTAMPTZ;
ALTER TABLE spybot_loginlink RENAME COLUMN code TO code_hash;
ALTER TABLE spybot_loginlink ALTER COLUMN code_hash SET DATA TYPE CHAR(64);
-- [jooq ignore start]
UPDATE spybot_loginlink
SET code_hash = encode(sha256(convert_to(rtrim(code_hash), 'UTF8')), 'hex'),
    expires_at = now();
-- [jooq ignore stop]
ALTER TABLE spybot_loginlink ALTER COLUMN expires_at SET NOT NULL;

-- Channel names are stored with ServerQuery escaping. TeamSpeak allows 40 characters
-- (TS3_MAX_SIZE_CHANNEL_NAME), and escaping can double each of them.
ALTER TABLE tschannel ALTER COLUMN name SET DATA TYPE VARCHAR(80);

-- Production (but no fresh database) has a unique index on the channel order. A leftover row of a
-- deleted channel could then block the channel sync, and nothing needs the order to be unique.
-- [jooq ignore start]
DROP INDEX IF EXISTS idx_17643_order;
-- [jooq ignore stop]

-- Login sessions (Spring Session JDBC), so that they survive restarts and can be ended per user.
CREATE TABLE spring_session (
    primary_id CHAR(36) NOT NULL PRIMARY KEY,
    session_id CHAR(36) NOT NULL,
    creation_time BIGINT NOT NULL,
    last_access_time BIGINT NOT NULL,
    max_inactive_interval INT NOT NULL,
    expiry_time BIGINT NOT NULL,
    principal_name VARCHAR(100)
);

CREATE UNIQUE INDEX spring_session_ix1 ON spring_session (session_id);
CREATE INDEX spring_session_ix2 ON spring_session (expiry_time);
CREATE INDEX spring_session_ix3 ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id CHAR(36) NOT NULL REFERENCES spring_session (primary_id) ON DELETE CASCADE,
    attribute_name VARCHAR(200) NOT NULL,
    attribute_bytes BYTEA NOT NULL,
    PRIMARY KEY (session_primary_id, attribute_name)
);
