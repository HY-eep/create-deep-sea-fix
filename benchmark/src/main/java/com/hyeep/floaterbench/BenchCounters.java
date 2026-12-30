package com.hyeep.floaterbench;

/** Global counters incremented by the test-only mixins. */
public final class BenchCounters {
    public static long fluidLevelCalls;
    public static long fluidChunkCalls;
    public static long handleCalls;
    public static long velocityObjectCalls;
    public static long velocitySubCalls;
    public static long wakeUpCalls;
    public static long impulseCalls;

    private BenchCounters() {
    }

    public static void reset() {
        fluidLevelCalls = 0;
        fluidChunkCalls = 0;
        handleCalls = 0;
        velocityObjectCalls = 0;
        velocitySubCalls = 0;
        wakeUpCalls = 0;
        impulseCalls = 0;
    }
}
