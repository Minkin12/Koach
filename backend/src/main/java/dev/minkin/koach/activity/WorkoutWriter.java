package dev.minkin.koach.activity;

import dev.minkin.koach.ingest.hae.types.WorkoutRecord;
import org.springframework.stereotype.Service;

@Service
public class WorkoutWriter {

    private final WorkoutRepository workoutRepository;

    public WorkoutWriter(WorkoutRepository workoutRepository) {
        this.workoutRepository = workoutRepository;
    }

    public void upsert(WorkoutRecord workout) {
        workoutRepository.saveOrUpdate(workout);
    }
}
