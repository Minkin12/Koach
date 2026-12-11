package dev.minkin.koach.activity;

import dev.minkin.koach.ingest.hae.types.WorkoutRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@Repository
public class WorkoutRepository {

    JdbcClient db;

    public WorkoutRepository(JdbcClient db) {
        this.db = db;
    }

    public void saveOrUpdate(WorkoutRecord workout) {
        this.db.sql("""
                        INSERT INTO workout (source, external_id, started_at, ended_at, type, program, day_name, effort_score, energy_kcal, avg_hr_bpm)
                        VALUES (:source, :externalId, :startedAt, :endedAt, :type, :program, :dayName, :effortScore, :energyKcal, :avgHr)
                        ON CONFLICT (source, external_id) DO UPDATE
                        SET started_at  = EXCLUDED.started_at,
                            ended_at    = EXCLUDED.ended_at,
                            type        = EXCLUDED.type,
                            energy_kcal = EXCLUDED.energy_kcal,
                            avg_hr_bpm  = EXCLUDED.avg_hr_bpm,
                            effort_score = EXCLUDED.effort_score
                        RETURNING id;""").param("source", workout.source())
                .param("externalId", workout.externalId())
                .param("startedAt", OffsetDateTime.ofInstant(workout.startedAt(), ZoneOffset.UTC))
                .param("endedAt",   OffsetDateTime.ofInstant(workout.endedAt(),   ZoneOffset.UTC))
                .param("type", workout.type())
                .param("program", workout.program())
                .param("dayName", workout.dayName())
                .param("effortScore", workout.effortScore())
                .param("energyKcal", workout.energyKcal())
                .param("avgHr", workout.avgHrBpm())
                .query(Long.class)
                .single();
    }
}
