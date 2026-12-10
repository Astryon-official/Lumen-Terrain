package com.astryon.lte.events;

import com.astryon.lte.monitor.LTEStats;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TerrainGenerationObserverTest {
    @Test
    void ignoresLoadedChunksThatWereNotGenerated() {
        long observedBefore = LTEStats.GENERATED_CHUNKS_OBSERVED.get();

        TerrainGenerationObserver.onChunkLoad(null, null, false);

        assertEquals(observedBefore, LTEStats.GENERATED_CHUNKS_OBSERVED.get());
    }
}
