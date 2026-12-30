# Floater Benchmark Harness

This folder contains the **test-only** harness used to produce the numbers in
[`docs/benchmark.md`](../docs/benchmark.md). It is not part of the released
`create-deep-sea-fix.jar` and is not a gameplay mod.

What it does:

1. builds a 16×16×19 stone water tank and a 10×10×5 stone hull with a 10×10
   layer of `create_submarine:floater` (100 floaters);
2. assembles that structure into a Sable sub-level;
3. counts calls to the hot paths in `CompartmentTracker` and
   `SablePhysicsHelper`;
4. reports the totals after 100 server ticks.

The mod is inert unless the JVM is started with `-Dfloaterbench=true`.

Source layout:

- `src/main/java/com/hyeep/floaterbench/` — harness, counters, and test mod entry point;
- `src/main/java/com/hyeep/floaterbench/mixin/` — counting mixins;
- `src/main/resources/` — test-only mod metadata and mixin configuration.

It is not built or packaged by this repository. It was compiled separately
against the same 1.21.1 / NeoForge 21.1.249 libraries and the Create Deep Seas
2.2.4 / Sable 2.0.5 / Create 6.0.10 / Create Aeronautics 1.3.2 mod jars. The
resulting test jar is placed in a test instance's `mods` directory; run once
without `create-deep-sea-fix.jar` and once with it.

The two recorded results are in [`docs/benchmark-baseline.log`](../docs/benchmark-baseline.log)
and [`docs/benchmark-fixed.log`](../docs/benchmark-fixed.log).
