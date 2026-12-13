package dev.minkin.koach.activity;

import dev.minkin.koach.util.Jdbc;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Set;

@Repository
class WorkoutRepository {

    private final JdbcClient db;
    private final NamedParameterJdbcTemplate jdbc;       // JdbcClient has no batch API

    WorkoutRepository(JdbcClient db, NamedParameterJdbcTemplate jdbc) {
        this.db = db;
        this.jdbc = jdbc;
    }

    long saveOrUpdate(WorkoutRecord w) {
        return db.sql("""
                INSERT INTO workout (source, external_id, started_at, ended_at, type, program, day_name,
                                     effort_score, energy_kcal, avg_hr_bpm)
                VALUES (:source, :externalId, :startedAt, :endedAt, :type, :program, :dayName,
                        :effortScore, :energyKcal, :avgHr)
                ON CONFLICT (source, external_id) DO UPDATE
                SET started_at   = EXCLUDED.started_at,
                    ended_at     = EXCLUDED.ended_at,
                    type         = EXCLUDED.type,
                    program      = EXCLUDED.program,
                    day_name     = EXCLUDED.day_name,
                    effort_score = EXCLUDED.effort_score,
                    energy_kcal  = EXCLUDED.energy_kcal,
                    avg_hr_bpm   = EXCLUDED.avg_hr_bpm
                RETURNING id
                """)
                .param("source", w.source())
                .param("externalId", w.externalId())
                .param("startedAt", Jdbc.utc(w.startedAt()))
                .param("endedAt", Jdbc.utc(w.endedAt()), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("type", w.type())
                .param("program", w.program())
                .param("dayName", w.dayName())
                .param("effortScore", w.effortScore())
                .param("energyKcal", w.energyKcal())
                .param("avgHr", w.avgHrBpm())
                .query(Long.class)
                .single();
    }

    void ensureExercises(List<String> names) {
        if (names.isEmpty()) return;
        jdbc.batchUpdate(
                "INSERT INTO exercise (name) VALUES (:name) ON CONFLICT (name) DO NOTHING",
                names.stream().map(n -> new MapSqlParameterSource("name", n)).toArray(SqlParameterSource[]::new));
    }

    void deleteSets(long workoutId) {
        db.sql("DELETE FROM exercise_set WHERE workout_id = :id").param("id", workoutId).update();
    }

    void insertSets(long workoutId, List<ExerciseSet> sets) {
        if (sets.isEmpty()) return;
        SqlParameterSource[] rows = sets.stream()
                .map(s -> new MapSqlParameterSource()
                        .addValue("workoutId", workoutId)
                        .addValue("setIndex", s.setIndex())
                        .addValue("exercise", s.exercise())
                        .addValue("weightLb", s.weightLb(), Types.NUMERIC)
                        .addValue("reps", s.reps())
                        .addValue("repsLeft", s.repsLeft(), Types.INTEGER)
                        .addValue("durationS", s.durationS(), Types.INTEGER)
                        .addValue("rpe", s.rpe(), Types.NUMERIC)
                        .addValue("warmup", s.warmup()))
                .toArray(SqlParameterSource[]::new);
        jdbc.batchUpdate("""
                INSERT INTO exercise_set (workout_id, set_index, exercise, weight_lb, reps, reps_left,
                                          duration_s, rpe, is_warmup)
                VALUES (:workoutId, :setIndex, :exercise, :weightLb, :reps, :repsLeft,
                        :durationS, :rpe, :warmup)
                """, rows);
    }

    int deleteMissing(String source, Instant cutoff, Set<String> keep) {
        return db.sql("""
                DELETE FROM workout
                WHERE source = :source AND started_at >= :cutoff AND external_id NOT IN (:keep)
                """)
                .param("source", source)
                .param("cutoff", Jdbc.utc(cutoff))
                .param("keep", keep)
                .update();
    }

    long count(String source, Instant from) {
        return db.sql("SELECT count(*) FROM workout WHERE source = :source AND started_at >= :from")
                .param("source", source)
                .param("from", Jdbc.utc(from))
                .query(Long.class)
                .single();
    }
}