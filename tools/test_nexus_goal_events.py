import copy
import tempfile
import threading
import unittest
from unittest.mock import patch
from nexus_goal_events import GoalEvents, TTL

GOAL = "ed3d3017-0847-43fd-a9b6-8ba25d280e4b"

class Goals:
    def __init__(self):
        self.row = {"id":GOAL,"revision":1,"state":"OPEN","steps":[{"done":False}]}
    def list(self):
        return [copy.deepcopy(self.row)]

class Heartbeat:
    def __init__(self):
        self.data = {"enabled":True,"stale":False,"sample_ok":True,"last_sample":100,
                     "states":{"guardian":"READY","memory":"OK","codex":"NOT_STARTED","jobs":"OK","turns":"OK"}}
    def snapshot(self):
        return copy.deepcopy(self.data)

class Tests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
        self.goals=Goals();self.hb=Heartbeat();self.allowed=True;self.clock=100
        self.shared=threading.Lock()
        self.e=self.new()
    def new(self):
        return GoalEvents(self.tmp.name,self.goals,self.hb,lambda:self.allowed,self.shared,clock=lambda:self.clock,wall=lambda:1000)
    def arm(self,trigger="AFTER_60S"):
        return self.e.arm(GOAL,1,trigger)
    def status(self):
        return self.e.snapshot()["tasks"][0]["state"]
    def fresh(self):
        self.hb.data["last_sample"]+=60
    def test_delay_and_once(self):
        self.arm();self.fresh();self.clock+=59;self.e.tick();self.assertEqual(self.status(),"ARMED")
        self.clock+=1;self.e.tick();self.assertEqual(self.status(),"COMPLETE")
        before=self.e.snapshot();self.fresh();self.e.tick();self.assertEqual(self.e.snapshot(),before)
        self.assertFalse(self.goals.row["steps"][0]["done"])
    def test_healthy_new_sample(self):
        self.arm("NEXT_HEALTHY_SAMPLE");self.e.tick();self.assertEqual(self.status(),"ARMED")
        self.fresh();self.hb.data["states"]["memory"]="LOW_MEMORY";self.e.tick();self.assertEqual(self.status(),"ARMED")
        self.fresh();self.hb.data["states"]["memory"]="OK";self.e.tick();self.assertEqual(self.status(),"COMPLETE")
    def test_stale_and_busy(self):
        self.arm();self.fresh();self.clock+=60;self.hb.data["stale"]=True;self.e.tick();self.assertEqual(self.status(),"ARMED")
        self.hb.data["stale"]=False
        with self.shared:self.e.tick()
        self.assertEqual(self.status(),"ARMED");self.e.tick();self.assertEqual(self.status(),"COMPLETE")
    def test_cancel_on_revision_or_permission(self):
        self.arm();self.goals.row["revision"]=2;self.e.tick();self.assertEqual(self.status(),"CANCELLED")
        self.goals.row["revision"]=1;self.arm();self.allowed=False;self.e.tick();self.assertEqual(self.status(),"CANCELLED")
    def test_expiration(self):
        self.arm();self.clock+=TTL;self.e.tick();self.assertEqual(self.status(),"EXPIRED")
    def test_restart_no_replay(self):
        self.arm();self.e=self.new();self.assertEqual(self.status(),"INTERRUPTED")
        self.fresh();self.clock+=1000;self.e.tick();self.assertEqual(self.status(),"INTERRUPTED")
    def test_one_armed_and_delete(self):
        row=self.arm()
        with self.assertRaises(ValueError):self.arm()
        with self.assertRaises(ValueError):self.e.change(row["id"],"delete")
        self.e.change(row["id"],"cancel");self.assertEqual(self.status(),"CANCELLED")
        self.e.change(row["id"],"delete");self.assertEqual(self.e.snapshot()["tasks"],[])
    def test_failure_closed(self):
        self.arm();self.clock+=60;self.fresh()
        with patch("nexus_goal_events.os.replace",side_effect=OSError("disk")):self.e.tick()
        self.assertTrue(self.e.snapshot()["storage_error"])
        self.assertEqual(self.new().snapshot()["tasks"][0]["state"],"INTERRUPTED")
    def test_arm_rejects_stale_and_closed_goal(self):
        self.hb.data["stale"]=True
        with self.assertRaises(ValueError):self.arm()
        self.hb.data["stale"]=False;self.goals.row["state"]="PAUSED"
        with self.assertRaises(ValueError):self.arm()

if __name__=="__main__":unittest.main()
