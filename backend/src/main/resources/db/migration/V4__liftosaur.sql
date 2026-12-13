-- Lifting weights are stored in pounds, as logged in Liftosaur (kg input is converted by the parser).
-- numeric(6, 2) holds every lb value exactly (27.5, 38.5, 107.5) up to 9999.99.
ALTER TABLE exercise_set RENAME COLUMN weight_kg TO weight_lb;

-- Unilateral sets ("12|10"): reps = right side, reps_left = left side.
ALTER TABLE exercise_set ADD COLUMN reps_left int CHECK (reps_left >= 0);

-- Timed sets / holds ("1x1 0lb 52s"): seconds held (right side for unilateral holds).
ALTER TABLE exercise_set ADD COLUMN duration_s int CHECK (duration_s >= 0);
