package dev.minkin.koach.activity;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Set;

@Service
public class WorkoutWriter {

    private final WorkoutRepository workoutRepository;

    public WorkoutWriter(WorkoutRepository workoutRepository) {
        this.workoutRepository = workoutRepository;
    }

    public void upsert(WorkoutRecord workout) {
        workoutRepository.saveOrUpdate(workout);
    }

    @Transactional
    public long upsertWithSets(WorkoutRecord workout, List<ExerciseSet> sets) {
        long id = workoutRepository.saveOrUpdate(workout);
        workoutRepository.ensureExercises(sets.stream().map(ExerciseSet::exercise).distinct().toList());
        workoutRepository.deleteSets(id);
        workoutRepository.insertSets(id, sets);
        return id;
    }

    @Transactional
    public int deleteMissing(String source, Instant cutoff, Set<String> keep) {
        return workoutRepository.deleteMissing(source, cutoff, keep);
    }

    public long count(String source, Instant from) {
        return workoutRepository.count(source, from);
    }
}
