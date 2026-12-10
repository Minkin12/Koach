CREATE TABLE raw_event
(
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source       text        NOT NULL, -- 'health_auto_export', 'liftosaur', 'withings'
    kind         text        NOT NULL, -- 'metrics', 'workouts', 'measures', ...
    received_at  timestamptz NOT NULL DEFAULT now(),
    payload      jsonb       NOT NULL,
    payload_hash text        NOT NULL, -- sha256 of payload; exact resends are no-ops
    processed_at timestamptz,
    attempts     int         NOT NULL DEFAULT 0,
    error        text,
    UNIQUE (source, payload_hash)
);
-- the dispatcher's queue
CREATE INDEX raw_event_pending ON raw_event (received_at) WHERE processed_at IS NULL;

CREATE TABLE import_file
(
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    filename      text   NOT NULL,
    size_bytes    bigint NOT NULL,
    sha256        text   NOT NULL UNIQUE, -- same file twice = no-op
    type          text   NOT NULL CHECK (type IN ('apple_health', 'mfp_csv')),
    status        text   NOT NULL DEFAULT 'pending'
        CHECK (status IN ('pending', 'running', 'done', 'failed')),
    rows_imported bigint NOT NULL DEFAULT 0,
    started_at    timestamptz,
    finished_at   timestamptz,
    error         text
);

CREATE TABLE job_run
(
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    job         text        NOT NULL, -- 'sync_withings', 'analysis', 'import:42', ...
    started_at  timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    status      text        NOT NULL DEFAULT 'running'
        CHECK (status IN ('running', 'ok', 'failed')),
    error       text,
    details     jsonb                 -- counts, cursors, durations
);
CREATE INDEX job_run_recent ON job_run (job, started_at DESC);

CREATE TABLE oauth_token
(
    provider      text PRIMARY KEY, -- 'withings'
    access_token  text        NOT NULL,
    refresh_token text        NOT NULL,
    expires_at    timestamptz NOT NULL,
    scope         text,
    updated_at    timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE sync_cursor
(
    source     text PRIMARY KEY, -- e.g. Withings 'lastupdate', Liftosaur last date
    cursor     text        NOT NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);