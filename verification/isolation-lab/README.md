# Isolated control-network simulation

This is a non-production experiment, not an actual SCADA system. The controller
only increments a synthetic counter; it never connects to equipment. The public
service has no control or script execution API.

```text
mock controller --writes--> Docker volume --read-only--> public status server
  internal network                                         public network
  no published port                                        127.0.0.1:18080
```

The controller and public server share no Docker network. Only the controller
can write the volume from within its container; the public container mounts it
read-only. Both run without Linux capabilities, as non-root, with read-only
root filesystems. A one-shot, networkless root container only initializes volume
ownership. Each controller update replaces the snapshot atomically. The public
server returns HTTP 503 instead of presenting telemetry older than five seconds
as current. Both services have a Docker `unless-stopped` restart policy.

## Run and verify

Requires Docker Engine, Docker Compose v2, and Python 3. No real control
network or hardware is needed.

```sh
docker compose -f verification/isolation-lab/compose.yml up -d
curl http://127.0.0.1:18080/status
docker compose -f verification/isolation-lab/compose.yml down --volumes
python3 verification/isolation-lab/test_lab.py
```

`LAB_PORT` changes the loopback-bound host port. The test uses a separate,
randomly named Compose project and cleans up its own containers and volume. It
checks the host port, direct network access and attempted writes from the
public container, then stops the public container and checks that the controller
counter advances. Finally it stops the controller and checks that old telemetry
is rejected. The restart policy is configured but not fault-injection tested.
The test pulls the `python:3.12-alpine` image if necessary. Run it only on a
trusted Docker host; it uses the host's Docker daemon.

## Security boundary and limitations

This is a **software simulation**, not an air gap or a physical one-way data
diode. The two containers share a host, kernel, Docker daemon, and storage.
Host or Docker administrator compromise, a container escape, host resource
exhaustion, misconfiguration, or a malicious Docker image can compromise both
sides. A read-only mount limits writes by the public container; it does not
establish a certified unidirectional channel. The experiment demonstrates only
the tested conditions, not availability under every failure or attack. Do not
connect it to real industrial infrastructure.

The public listener is deliberately bound to loopback. Making it internet
accessible requires a separately reviewed deployment, TLS, access controls,
monitoring, rate limiting, and upstream DDoS protection. This lab does not
implement user authentication or DDoS protection. Telemetry is intentionally
public within the scope of the listener; do not put sensitive data in it.

J.E.S.U.S-Snoak and New Generation SCADA are **not included** in this lab.
For a separate J.E.S.U.S deployment, do not publish management port 9090; set
`SNOAK_API_KEY`, keep script-driven recovery disabled unless explicitly
authorized, and follow the root README's gateway and operating requirements.
An unset API key currently allows unauthenticated `/python/run` requests.
This lab makes no claim that New Generation SCADA already has network
isolation or real user authentication.
