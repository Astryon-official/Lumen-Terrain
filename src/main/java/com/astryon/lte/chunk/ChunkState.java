package com.astryon.lte.chunk;

public enum ChunkState {

    QUEUED,
    ANALYZING,
    PREPARING_CPU,
    PROCESSING_CPU,
    PROCESSING_GPU,
    COMPUTED,
    COMPLETE,
    FAILED

}
