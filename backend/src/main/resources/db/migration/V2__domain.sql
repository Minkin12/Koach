-- HR, HRV, resting HR, steps, active energy, ...
CREATE TABLE sample
(
    metric text             NOT NULL, -- 'hr_bpm', 'hrv_ms', 'rhr_bpm', 'steps', 'active_kcal'
    ts     timestamptz      NOT NULL,
    ts_end timestamptz,               -- for interval data like steps
    value  double precision NOT NULL,
    source text             NOT NULL, -- 'apple_watch', 'iphone', ...
    PRIMARY KEY (metric, ts, source)  -- also serves (metric, ts) range queries
);

CREATE TABLE sleep_night
(
    night        date PRIMARY KEY, -- the date HAE assigns (wake-up day)
    source       text NOT NULL,
    sleep_start  timestamptz,
    sleep_end    timestamptz,
    in_bed_start timestamptz,
    in_bed_end   timestamptz,
    total_h      numeric(4, 2),
    core_h       numeric(4, 2),
    deep_h       numeric(4, 2),
    rem_h        numeric(4, 2),
    awake_h      numeric(4, 2)
);

CREATE TABLE exercise
(
    name              text PRIMARY KEY, -- Liftosaur name, e.g. 'Squat, Barbell'
    primary_muscle    text,
    secondary_muscles text[] NOT NULL DEFAULT '{}'
);

CREATE TABLE workout
(
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source       text        NOT NULL, -- 'liftosaur', 'apple_watch'
    external_id  text        NOT NULL, -- Liftosaur history id, Apple workout UUID
    started_at   timestamptz NOT NULL,
    ended_at     timestamptz,
    type         text        NOT NULL, -- 'strength', 'walking', ...
    program      text,
    day_name     text,
    effort_score numeric(4, 1) CHECK (effort_score BETWEEN 0 AND 10),
    energy_kcal  numeric(7, 1),
    avg_hr_bpm   numeric(5, 1),
    UNIQUE (source, external_id)
);
CREATE INDEX workout_started ON workout (started_at);

CREATE TABLE exercise_set
(
    workout_id bigint  NOT NULL REFERENCES workout (id) ON DELETE CASCADE,
    set_index  int     NOT NULL,
    exercise   text    NOT NULL REFERENCES exercise (name),
    weight_kg  numeric(6, 2),
    reps       int     NOT NULL CHECK (reps >= 0),
    rpe        numeric(3, 1) CHECK (rpe BETWEEN 1 AND 10),
    is_warmup  boolean NOT NULL DEFAULT false,
    PRIMARY KEY (workout_id, set_index)
);
CREATE INDEX exercise_set_by_exercise ON exercise_set (exercise);

CREATE TABLE nutrition_day
(
    day       date NOT NULL,
    source    text NOT NULL, -- 'mfp_via_health', 'mfp_csv'
    kcal      numeric(7, 1),
    protein_g numeric(6, 1),
    carbs_g   numeric(6, 1),
    fat_g     numeric(6, 1),
    fiber_g   numeric(6, 1),
    PRIMARY KEY (day, source)
);

CREATE TABLE food_entry
( -- MFP CSV detail
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    day       date NOT NULL,
    meal      text,
    name      text NOT NULL,
    kcal      numeric(7, 1),
    protein_g numeric(6, 1),
    carbs_g   numeric(6, 1),
    fat_g     numeric(6, 1),
    import_id bigint REFERENCES import_file (id)
);
CREATE INDEX food_entry_day ON food_entry (day);

-- weight_kg, fat_mass_kg, muscle_mass_kg, bone_mass_kg, water_pct, visceral_fat,
-- bmr_kcal, standing_hr_bpm, vascular_age, nerve_health_score
CREATE TABLE body_measurement
(
    type   text          NOT NULL,
    ts     timestamptz   NOT NULL,
    value  numeric(8, 3) NOT NULL,
    source text          NOT NULL, -- 'withings'
    PRIMARY KEY (type, ts, source)
);