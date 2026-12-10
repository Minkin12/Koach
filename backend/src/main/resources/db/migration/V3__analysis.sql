CREATE TABLE daily_features
(
    day              date PRIMARY KEY,
    computed_at      timestamptz NOT NULL DEFAULT now(),
    hrv_ms           numeric(6, 1),
    hrv_z            numeric(5, 2),
    rhr_bpm          numeric(5, 1),
    rhr_z            numeric(5, 2),
    sleep_h          numeric(4, 2),
    steps            int,
    kcal_in          numeric(7, 1),
    protein_g        numeric(6, 1),
    weight_trend_kg  numeric(6, 2), -- EWMA
    readiness        numeric(5, 1), -- 0–100
    volume_by_muscle jsonb,         -- {"quads": 12, "chest": 9}
    e1rm             jsonb          -- {"Squat, Barbell": 142.5}
);

CREATE TABLE insight
(
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    day         date        NOT NULL,
    kind        text        NOT NULL, -- 'readiness', 'stall', 'tdee', 'volume_spike', 'weekly_report'
    payload     jsonb       NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now(),
    notified_at timestamptz,          -- ntfy sent
    UNIQUE (day, kind)
);