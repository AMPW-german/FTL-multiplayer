# Co-op server performance notes

## Preliminary 3-v-3 simulation sample

Environment: Windows, JDK 17.0.21.1 (Adoptium), JMH 1.36, one fork and one
benchmark thread. Each operation advances 60 confirmed active simulation ticks,
takes a snapshot every fourth tick, and resolves any headless event hold with
its first enabled continuation. The four-session operation advances four
independent 3-v-3 runtimes in parallel, then waits for all four.

Command:

```sh
XFTL_DATAFILE="$PWD/ftl.dat" ./gradlew jmhJar --no-daemon
XFTL_DATAFILE="$PWD/ftl.dat" java -jar build/libs/FTL-Multiplayer-jmh.jar \
  -wi 0 -i 1 -r 1s -f 1 -bm sample '.*CoopFleetCombatBenchmark.*'
```

The single-session sample captured 143 batches: mean 7,057.952 us/batch, p50
5,472.256 us, p95 15,476.326 us, and max 47,054.848 us. Each batch contains 60
active ticks plus 15 snapshots.

The four-session sample captured 65 batches: mean 15,426.544 us/batch, p50
12,320.768 us, p95 31,411.405 us, and max 69,468.160 us. Each batch contains 60
ticks and snapshots for each of four sessions, advanced concurrently. This is
a CPU-throughput baseline; batch latency is not a per-tick p95 measurement.

These short samples confirm active simulation and basic shared-content
concurrency, but do not prove the plan's 16 ms per-step target or session
capacity. They also do not force sustained boarding/dense hazards, record
snapshot byte sizes, inspect actual server writer/socket queue backlogs, or
measure TCP command confirmation. Run longer samples with
`-wi 5 -i 10 -w 2s -r 10s -f 3`, add those combat conditions and server metrics,
then use the results to set the production session limit.
