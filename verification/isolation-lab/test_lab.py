"""Run the isolated demo and check its boundaries against the Docker daemon."""

import json
import os
from pathlib import Path
import socket
import subprocess
import time
import unittest
import urllib.error
import urllib.request
import uuid

HERE = Path(__file__).resolve().parent


class IsolationLabTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.project = "isolation-lab-" + uuid.uuid4().hex[:12]
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            cls.port = sock.getsockname()[1]
        cls.env = dict(os.environ, LAB_PORT=str(cls.port))
        try:
            cls.compose("up", "-d", "--wait", "--wait-timeout", "90")
            cls.wait_status()
        except BaseException:
            cls.compose("down", "--volumes", "--remove-orphans", check=False)
            raise

    @classmethod
    def tearDownClass(cls):
        cls.compose("down", "--volumes", "--remove-orphans")

    @classmethod
    def compose(cls, *args, check=True):
        result = subprocess.run(
            ["docker", "compose", "-p", cls.project, "-f", str(HERE / "compose.yml"), *args],
            env=cls.env, text=True, capture_output=True,
        )
        if check and result.returncode:
            raise RuntimeError(f"docker compose {' '.join(args)} failed:\n{result.stdout}{result.stderr}")
        return result

    @classmethod
    def wait_status(cls, host=False):
        deadline = time.monotonic() + 20
        while time.monotonic() < deadline:
            if host:
                try:
                    with urllib.request.urlopen(f"http://127.0.0.1:{cls.port}/status", timeout=2) as response:
                        return json.load(response)
                except (OSError, urllib.error.HTTPError):
                    pass
            else:
                result = cls.compose(
                    "exec", "-T", "public", "python", "-c",
                    "import urllib.request; print(urllib.request.urlopen("
                    "'http://127.0.0.1:8080/status', timeout=2).read().decode())",
                    check=False,
                )
                if result.returncode == 0:
                    return json.loads(result.stdout)
            time.sleep(0.25)
        raise AssertionError("public telemetry did not become available" + (" on host port" if host else ""))

    def test_01_published_host_port(self):
        self.assertEqual(self.wait_status(host=True)["mode"], "simulation")

    def test_02_isolation_and_independent_operation(self):
        first = self.wait_status()
        self.assertEqual(first["mode"], "simulation")
        post_probe = (
            "import urllib.request, urllib.error\n"
            "request = urllib.request.Request('http://127.0.0.1:8080/status', data=b'{}', method='POST')\n"
            "try: urllib.request.urlopen(request, timeout=3)\n"
            "except urllib.error.HTTPError as error: assert error.code == 501\n"
            "else: raise AssertionError('POST unexpectedly accepted')"
        )
        self.compose("exec", "-T", "public", "python", "-c", post_probe)

        controller_id = self.compose("ps", "-q", "controller").stdout.strip()
        inspect = subprocess.run(
            ["docker", "inspect", controller_id], check=True, capture_output=True, text=True
        )
        networks = json.loads(inspect.stdout)[0]["NetworkSettings"]["Networks"]
        controller_ip = next(iter(networks.values()))["IPAddress"]
        self.assertTrue(controller_ip)
        self.assertEqual(len(networks), 1)
        self.assertFalse(json.loads(inspect.stdout)[0]["HostConfig"]["PortBindings"])
        self.compose(
            "exec", "-T", "controller", "python", "-c",
            "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8080/health', timeout=3).read()",
        )
        self.compose(
            "exec", "-T", "public", "python", "-c",
            "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8080/status', timeout=3).read()",
        )

        # A compromised public process cannot connect to the controller or write telemetry.
        probe = (
            "import socket,sys; s=socket.socket(); s.settimeout(3); "
            "sys.exit(1 if s.connect_ex((sys.argv[1],8080)) == 0 else 0)"
        )
        self.compose("exec", "-T", "public", "python", "-c", probe, controller_ip)
        write_probe = (
            "from pathlib import Path; import sys\n"
            "try: Path('/telemetry/status.json').write_text('tampered')\n"
            "except OSError: sys.exit(0)\n"
            "sys.exit(1)"
        )
        self.compose("exec", "-T", "public", "python", "-c", write_probe)

        self.compose("stop", "public")
        before = self.control_snapshot()
        time.sleep(3)
        after = self.control_snapshot()
        self.assertGreater(after["sequence"], before["sequence"])
        self.compose("start", "public")
        self.assertGreaterEqual(self.wait_status()["sequence"], after["sequence"])

        self.compose("stop", "controller")
        time.sleep(6)
        stale_probe = (
            "import urllib.request, urllib.error\n"
            "try: urllib.request.urlopen('http://127.0.0.1:8080/status', timeout=3)\n"
            "except urllib.error.HTTPError as error: assert error.code == 503\n"
            "else: raise AssertionError('stale telemetry unexpectedly accepted')"
        )
        self.compose("exec", "-T", "public", "python", "-c", stale_probe)

    def control_snapshot(self):
        result = self.compose(
            "exec", "-T", "controller", "python", "-c",
            "from pathlib import Path; print(Path('/telemetry/status.json').read_text())",
        )
        return json.loads(result.stdout)


if __name__ == "__main__":
    unittest.main()
