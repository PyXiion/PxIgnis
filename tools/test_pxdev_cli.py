"""PxDev regression tests without Minecraft, Gradle, or Unix sockets."""
import contextlib
import io
import runpy
from pathlib import Path
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parent.parent
CLI = runpy.run_path(str(ROOT / "pxdev"))["main"].__globals__


class CliTests(unittest.TestCase):
    def test_stopped_instance_is_not_ready(self):
        with patch.dict(CLI, owned=lambda _: False):
            result = CLI["refresh_instance"](ROOT, {"state": "ready", "ready": True, "pid": 42})
        self.assertEqual(("stopped", False, None),
                         (result["state"], result["ready"], result["pid"]))

    def test_unreachable_server_is_not_reported_ready(self):
        def unavailable(*args):
            raise CLI["PxdevError"]("unavailable")
        with patch.dict(CLI, owned=lambda _: True, home_call=unavailable, client_call=unavailable):
            for kind, state in (("server", "ready"), ("client", "in_world")):
                result = CLI["refresh_instance"](ROOT, {"kind": kind, "name": "alice",
                                                          "state": state, "ready": True, "pid": 42})
                self.assertEqual(("unknown", None, state),
                                 (result["state"], result["ready"], result["last_known_state"]))

    def test_logs_reject_nonpositive_count(self):
        from types import SimpleNamespace
        for lines in (0, -1):
            with self.assertRaises(CLI["PxdevError"]) as raised:
                CLI["cmd_logs"](SimpleNamespace(all=False, lines=lines), ROOT)
            self.assertEqual("invalid_arguments", raised.exception.status)

    def test_repl_workspace_and_generation_are_independent(self):
        for flag in ("--if-generation", "--session"):
            calls = []
            def request(env, name, msg, timeout):
                calls.append(msg)
                return {"ok": False, "status": "error", "error": "demo",
                        "session_token": "generation"}, []
            with patch.dict(CLI, home_call=request, resolve_env=lambda _: ROOT,
                            require_home=lambda *_: {"name": "alice"}), \
                    patch("sys.stdin", io.StringIO("bad()\n:quit\n")), \
                    contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                rc = CLI["main"](["repl", "--home", "alice", "--workspace", "scout-a", flag, "generation"])
            self.assertEqual(1, rc)
            self.assertEqual(("scout-a", "generation"), (calls[0]["session"], calls[0]["session_token"]))

    def test_tail_boundaries(self):
        for log in (b"", b"1", b"1\n", b"1\n\n", b"a" * 65530 + b"\n" + b"b" * 65537 + b"\nlast"):
            lines = log.splitlines(keepends=True)
            for n in (1, 2, 3, 10):
                with self.subTest(size=len(log), lines=n):
                    stream = io.BytesIO(log)
                    CLI["seek_log_tail"](stream, n)
                    self.assertEqual(b"".join(lines[-n:]), stream.read())


if __name__ == "__main__":
    unittest.main()
