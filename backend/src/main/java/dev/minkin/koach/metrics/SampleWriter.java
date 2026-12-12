package dev.minkin.koach.metrics;

import dev.minkin.koach.ingest.hae.types.Sample;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class SampleWriter {
    private final SampleRepository sampleRepository;

    public SampleWriter(SampleRepository sampleRepository) {
        this.sampleRepository = sampleRepository;
    }

    public void insertAll(List<Sample> samples) {
        List<Sample> unique = new ArrayList<>(samples.stream()
                .collect(Collectors.toMap(
                        s -> List.of(s.metric(), s.ts(), s.source()),
                        s -> s,
                        (a, b) -> b,                 // last one wins
                        LinkedHashMap::new))
                .values());
        sampleRepository.upsertAll(unique);
    }
}
