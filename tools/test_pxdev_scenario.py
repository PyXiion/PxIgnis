import contextlib
import io
import json
import runpy
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parent.parent
CLI = runpy.run_path(str(ROOT / "pxdev"))["main"].__globals__


class ScenarioTests(unittest.TestCase):
    def run_scenario(self, checks, drift=None):
        with tempfile.TemporaryDirectory() as d:
            tmp = Path(d)
            (tmp / "input.lua").write_text("do_input()")
            (tmp / "check.lua").write_text("return check_server()")
            (tmp / "scenario.json").write_text(json.dumps({"steps": [{
                "name": "button", "input": "input.lua", "check": "check.lua",
                "client": "alice", "timeout_ms": 260, "poll_ms": 100
            }]}))
            (tmp / "proc.log").write_text("button state\n")
            calls = []
            checks = iter(checks)
            class FakeClock:
                now = 120.0
                def monotonic(self):
                    return self.now
                def sleep(self, seconds):
                    self.now += seconds
            def transport(env, name, request, timeout):
                if request["op"] == "status":
                    return {"ok":True,"status":"ok","session_token":"before"}, []
                calls.append((request["source"], timeout, request["session_token"]))
                if request["source"] == "do_input()":
                    if drift == "input":
                        return {"ok":False,"status":"stale_session","session_token":"after"}, []
                    return {"ok":True,"status":"ok","session_token":"before"}, []
                if request["source"] == "return check_server()":
                    return {"ok":True,"status":"ok","values":[next(checks, False),{"score":1}], "diagnostics":[],
                            "session_token":"after" if drift=="check" else "before"}, []
                return {"ok":True,"status":"ok","values":[{"$image": 1}],"images":[{"mime":"image/png"}]}, [b"test image bytes"]
            with patch.dict(CLI, require_home=lambda *_:{"name":"dev"}, resolve_env=lambda _:tmp,
                            home_call=transport, find_instance=lambda *_:{"log":str(tmp / "proc.log")},
                            time=FakeClock()), contextlib.redirect_stdout(io.StringIO()) as out:
                code = CLI["main"](["scenario","--home","dev",str(tmp / "scenario.json")])
            reply = json.loads(out.getvalue())
            return code, reply, calls

    def test_input_once_then_retry_check(self):
        code, reply, calls = self.run_scenario([False, True])
        self.assertEqual((code, reply["status"]), (0, "passed"))
        self.assertEqual([s for s, _, _ in calls], ["do_input()", "return check_server()", "return check_server()"])
        self.assertGreater(calls[1][1], calls[2][1])
        self.assertTrue(all(token=="before" for _,_,token in calls))

    def test_failed_expectation_reports_frame_log_and_deadline(self):
        code, reply, calls = self.run_scenario([])
        step = reply["steps"][0]
        self.assertEqual((code, step["status"], step["attempts"], step["elapsed_ms"]), (1, "timeout", 3, 260))
        self.assertEqual(step["logs"], {"dev":"button state","alice":"button state"})
        self.assertEqual(len(step["failure_observation"]["images"]), 1)
        self.assertEqual(calls[-1][1], 5.0)

    def test_check_requires_boolean_not_truthy(self):
        code, reply, _ = self.run_scenario([1])
        self.assertEqual((code, reply["status"]), (1, "invalid_check_result"))

    def test_reload_before_input_or_between_input_and_check_never_passes(self):
        for drift in ("input","check"):
            with self.subTest(drift=drift):
                code, reply, calls = self.run_scenario([True], drift=drift)
                self.assertEqual((code,reply["status"]), (1,"generation_changed"))
                self.assertEqual(reply["steps"][0]["generation"],
                                 {"expected":"before","observed":"after"})
                self.assertEqual([s for s,_,_ in calls].count("do_input()"),1)
                self.assertEqual(calls[-1][2],None) # observational frame only, never a retried input
                self.assertTrue(all(t=="before" for _,_,t in calls[:-1]))

    def test_pack_stages_by_digest_and_selects_only_it(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            game = root / "game"
            game.mkdir()
            src = root / "arbitrary.zip"
            with zipfile.ZipFile(src, "w") as f:
                f.writestr("pack.mcmeta", '{"pack":{"description":"fixture","pack_format":75}}')
            (game / "options.txt").write_text('fov:0.3\nresourcePacks:["older"]\n')
            staged = CLI["stage_resource_pack"](src, game)
            self.assertNotIn("verification", staged)
            self.assertEqual(Path(staged["path"]).read_bytes(), src.read_bytes())
            self.assertIn(staged["sha256"], staged["id"])
            self.assertIn("fov:0.3", (game / "options.txt").read_text())
            self.assertNotIn("older", (game / "options.txt").read_text())

    def test_bad_pack_leaves_options_unchanged(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            src = root / "bad.zip"
            src.write_bytes(b"not a zip")
            with self.assertRaises(CLI["PxdevError"]):
                CLI["stage_resource_pack"](src, root)
            self.assertEqual(list((root / "resourcepacks").iterdir()), [])
            self.assertFalse((root / "options.txt").exists())


if __name__ == "__main__":
    unittest.main()
