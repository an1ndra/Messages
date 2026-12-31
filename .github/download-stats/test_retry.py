import os
import subprocess
import tempfile
import unittest
from pathlib import Path

RETRY = str(Path(__file__).with_name("retry.sh"))


class RetryTest(unittest.TestCase):
    def _run(self, delays, command, initial="0", extra_env=None):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        log = Path(tmp.name) / "sleep.log"
        bin_dir = Path(tmp.name) / "bin"
        bin_dir.mkdir()
        fake_sleep = bin_dir / "sleep"
        fake_sleep.write_text(f'#!/usr/bin/env bash\necho "$1" >> "{log}"\n')
        fake_sleep.chmod(0o755)
        env = os.environ.copy()
        env.update(
            {
                "INITIAL_DELAY": str(initial),
                "RETRY_DELAYS": delays,
                "PATH": f"{bin_dir}:{env['PATH']}",
                "SLEEP_LOG": str(log),
            }
        )
        if extra_env:
            env.update(extra_env)
        result = subprocess.run(
            ["bash", RETRY] + command,
            env=env,
            capture_output=True,
            text=True,
        )
        sleeps = log.read_text().split() if log.exists() else []
        return result, sleeps

    def test_retries_with_the_scheduled_delays_until_success(self):
        result, sleeps = self._run(
            "3600 7200",
            ["bash", "-c", 'n=$(cat "$SLEEP_LOG.count" 2>/dev/null || echo 0); n=$((n+1)); echo $n > "$SLEEP_LOG.count"; [ $n -ge 3 ]'],
        )
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(["3600", "7200"], sleeps)
        self.assertIn("waiting 3600s before retry 2", result.stderr)
        self.assertIn("waiting 7200s before retry 3", result.stderr)

    def test_initial_delay_runs_before_a_single_final_attempt(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        log = Path(tmp.name) / "sleep.log"
        bin_dir = Path(tmp.name) / "bin"
        bin_dir.mkdir()
        fake_sleep = bin_dir / "sleep"
        fake_sleep.write_text(f'#!/usr/bin/env bash\necho "$1" >> "{log}"\n')
        fake_sleep.chmod(0o755)
        env = os.environ.copy()
        env.update(
            {
                "INITIAL_DELAY": "18000",
                "RETRY_DELAYS": "",
                "PATH": f"{bin_dir}:{env['PATH']}",
            }
        )
        result = subprocess.run(
            ["bash", RETRY, "true"], env=env, capture_output=True, text=True
        )
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(["18000"], log.read_text().split())

    def test_exhausted_retries_return_the_last_failure_status(self):
        result, sleeps = self._run("0 0", ["bash", "-c", "exit 7"])
        self.assertEqual(7, result.returncode)
        self.assertEqual(["0", "0"], sleeps)
        self.assertIn("no retries remain", result.stderr)


if __name__ == "__main__":
    unittest.main()
