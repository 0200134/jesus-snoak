# Jesus-Snoak

High-assurance integrated platform combining:

- [`snoak/`](snoak): sandboxed Python-syntax interpreter in Java 21 (error prevention), from https://github.com/0200134/snoak
- [`jesus-system/`](jesus-system): J.E.S.U.S fault detection and recovery, integrated on Java 21, from https://github.com/0200134/Jesus_system

Each subdirectory keeps its own README, build and license; full commit history of both is preserved.

Status: integrated development stage. Snoak execution and J.E.S.U.S watchdog recovery are connected; the platform is not certified for operational deployment.

## Unified build

Run both modules and the combined integration tests from the repository root:

```bash
mvn test
```

The J.E.S.U.S application also embeds Snoak and exposes script host functions:

- `jesus_status()` - latest watchdog vitals
- `jesus_targets()` - matching process PIDs
- `jesus_eject(reason)` - opt-in destructive recovery

Script-driven ejection is disabled by default. Enable it explicitly with
`JESUS_PYTHON_CONTROL_ENABLED=true` and protect `/python/run` with
`SNOAK_API_KEY`.

## Optional Quartz side engine

`com.snoak.py.QuartzEngine` provides an opt-in JNI interface to the separately
built `quartz-crab-runtimes` integer-bytecode prototype. It is not a JVM
implementation, class-file loader, or Snoak sandbox; it does not expose
bytecode execution to scripts or HTTP. JNI loads and executes in a short-lived
child JVM so native crashes and hangs do not take down or indefinitely block the
calling JVM. The worker is terminated after five seconds, and its stdout protocol
is size-limited. This is process isolation only: the worker retains the caller's
OS identity and permissions, so it is not an OS security sandbox. Only load it
for trusted bytecode in environments where native code is permitted.

On Linux, build the native library in a checkout of
`0200134/quartz-crab-runtimes` with `make jni` (GNAT, GPRbuild, a C compiler,
and a JDK are required). Then put its `lib` directory on `java.library.path`,
call `QuartzEngine.load()`, and use `execute(byte[])`. Missing libraries and
native errors are reported explicitly. To run the optional integration test:

```bash
mvn -pl snoak -Dquartz.native.tests=true \
  -DargLine="-Djava.library.path=/absolute/path/to/quartz-crab-runtimes/lib" test
```

`com.snoak.py.XaiSimulator.run(path, timeout)` can separately launch a trusted
build of `0200134/xai_ada` and collect its combined textual output and exit
code. The runner enforces a five-minute maximum and a 64 KiB output limit.
It is a simulation-only integration, not an aircraft control interface; it is
not exposed to scripts or HTTP.

## Ada/SPARK validation

`verification/ada-spark/` contains an independent SPARK-compatible validation
model for Snoak execution-result limits and J.E.S.U.S recovery reports and
resurrection-guard transitions. Its executable runs representative positive
and negative checks; the integrated workflow builds and runs it alongside the
Java test suite. This checks the declared contracts and modeled invariants, not
formal correctness of the Java implementations themselves. Build and run it
locally with GNAT and GPRbuild:

```bash
gprbuild -P verification/ada-spark/verify.gpr
verification/ada-spark/bin/verify_main
```

## Research and reproducibility

See [research directions](docs/RESEARCH.md) for implementation-grounded study
ideas and limitations, and [benchmarking instructions](docs/BENCHMARKING.md)
for repeatable Snoak measurements. Citation metadata is provided in
[`CITATION.cff`](CITATION.cff).
