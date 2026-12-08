import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from nexus_heartbeat import Heartbeat, INTERVAL, MAX_EVENTS, project

BASE = {"guardian":"READY","memory":"OK","codex":"NOT_STARTED","jobs":"OK","turns":"OK"}

class Clock:
    def __init__(self): self.t = 100
    def __call__(self): return self.t

class HeartbeatTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.clock = Clock()
        self.states = dict(BASE)
        self.h = Heartbeat(self.temp.name, lambda:dict(self.states), monotonic=self.clock, wall=self.clock)

    def advance(self, seconds=INTERVAL):
        self.clock.t += seconds
        return self.h.tick()

    def test_interval_and_stale(self):
        self.assertTrue(self.h.start())
        self.assertTrue(self.h.tick())
        self.assertFalse(self.h.tick())
        self.assertFalse(self.advance(59))
        self.assertTrue(self.advance(1))
        self.clock.t += 121
        self.assertTrue(self.h.snapshot()["stale"])
        self.assertTrue(self.h.tick())
        self.assertIn("TICK_GAP",[e["event"] for e in self.h.snapshot()["events"]])

    def test_transition_and_bounds(self):
        self.h.start();self.h.tick()
        for i in range(60):
            self.states["memory"]="LOW_MEMORY" if i%2==0 else "OK"
            self.advance()
        events=self.h.snapshot()["events"]
        self.assertEqual(len(events),MAX_EVENTS)
        self.assertEqual(events[0]["event"],"STATE_CHANGED")
        self.assertEqual(events[0]["service"],"memory")

    def test_restart_unknown_vs_clean(self):
        self.h.start();self.h.tick()
        next_h=Heartbeat(self.temp.name,lambda:BASE,monotonic=self.clock,wall=self.clock)
        self.assertTrue(next_h.start())
        self.assertEqual(next_h.snapshot()["events"][1]["event"],"PREVIOUS_STOP_UNKNOWN")
        self.assertIsNone(next_h.snapshot()["states"])
        next_h.stop()
        final=Heartbeat(self.temp.name,lambda:BASE,monotonic=self.clock,wall=self.clock)
        self.assertTrue(final.start())
        self.assertEqual(final.snapshot()["events"][1]["event"],"STOPPED")

    def test_sampler_failure_recovery(self):
        self.h.start();self.h.tick()
        self.states["memory"]="invalid"
        self.advance()
        self.assertFalse(self.h.snapshot()["sample_ok"])
        self.assertIsNone(self.h.snapshot()["states"])
        self.states["memory"]="OK"
        self.advance()
        self.assertTrue(self.h.snapshot()["sample_ok"])
        self.assertEqual(self.h.snapshot()["events"][0]["event"],"SAMPLE_RECOVERED")

    def test_corrupt_storage_preserved(self):
        self.h.path.write_text("invalid")
        self.assertFalse(self.h.start())
        self.assertTrue(self.h.snapshot()["storage_error"])
        self.assertEqual(self.h.path.read_text(),"invalid")

    def test_save_failure_stops_monitor(self):
        self.h.start()
        with patch.object(self.h,"_save",side_effect=OSError("disk")):
            self.assertFalse(self.h.tick())
        self.assertFalse(self.h.snapshot()["enabled"])
        self.assertTrue(self.h.snapshot()["storage_error"])

    def test_projection(self):
        sample={"guardian_ready":True,"guardian_paused":True,"admission":"LOW_MEMORY",
                "codex_process":"NOT_STARTED","ledger_error":True}
        self.assertEqual(project(sample,None),{"guardian":"PAUSED","memory":"LOW_MEMORY",
            "codex":"NOT_STARTED","jobs":"LEDGER_ERROR","turns":"UNKNOWN"})

if __name__=="__main__":
    unittest.main()
