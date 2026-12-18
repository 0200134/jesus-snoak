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
