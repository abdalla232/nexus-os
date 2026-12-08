import unittest
import uuid
import nexus_chat_v3 as v3

class Validation(unittest.TestCase):
    def data(self):
        return {"id":str(uuid.uuid4()),"session":str(uuid.uuid4()),"prompt":"hello","history":[],"model":"example","effort":"low","tier":"default"}
    def test_valid(self):
        d=self.data()
        self.assertEqual(v3.validate(d),d)
    def test_bad_id(self):
        d=self.data();d["id"]="bad"
        with self.assertRaises(ValueError):v3.validate(d)
    def test_bad_history(self):
        d=self.data();d["history"]=[{"user":"hi"}]
        with self.assertRaises(ValueError):v3.validate(d)
    def test_history_bound(self):
        d=self.data();d["history"]=[{"user":"hi","assistant":"ok"}]*13
        with self.assertRaises(ValueError):v3.validate(d)
    def test_bad_prompt(self):
        d=self.data();d["prompt"]=" "
        with self.assertRaises(ValueError):v3.validate(d)

class TurnStatusTests(unittest.TestCase):
    def setUp(self):
        import threading
        self.stop = threading.Event()
        self.id = str(uuid.uuid4())
        self.session = str(uuid.uuid4())
        self.key = (self.id, self.session)
        self.query = {"id": self.id, "session": self.session}
        with v3.ACTIVE_LOCK:
            self.old_active = v3.ACTIVE
            self.old_receipts = v3.RECENT_TURNS.copy()
            v3.ACTIVE = None
            v3.RECENT_TURNS.clear()

    def tearDown(self):
        with v3.ACTIVE_LOCK:
            v3.ACTIVE = self.old_active
            v3.RECENT_TURNS.clear()
            v3.RECENT_TURNS.update(self.old_receipts)

    def test_exact_active_and_stop_pending(self):
        with v3.ACTIVE_LOCK:
            v3.ACTIVE = (self.id, self.stop, self.session)
        self.assertEqual(v3.turn_status(self.query)["status"], "RUNNING")
        self.assertEqual(v3.turn_status({**self.query, "session": str(uuid.uuid4())})["status"], "UNKNOWN")
        self.stop.set()
        self.assertEqual(v3.turn_status(self.query)["status"], "STOPPING")

    def test_receipt_is_not_response_recovery(self):
        with v3.ACTIVE_LOCK:
            v3.record_turn_locked(self.key, "COMPLETED_ON_BRIDGE")
        self.assertEqual(v3.turn_status(self.query), {"status": "COMPLETED_ON_BRIDGE",
            "scope": "bridge_process", "response_recoverable": False})
        with v3.ACTIVE_LOCK:
            v3.RECENT_TURNS.clear()
        self.assertEqual(v3.turn_status(self.query)["status"], "UNKNOWN")

    def test_receipts_bounded(self):
        with v3.ACTIVE_LOCK:
            v3.record_turn_locked(self.key, "STOPPED_ON_BRIDGE")
            for _ in range(v3.MAX_TURN_RECEIPTS):
                v3.record_turn_locked((str(uuid.uuid4()), self.session), "FAILED_OR_INTERRUPTED")
        self.assertEqual(len(v3.RECENT_TURNS), v3.MAX_TURN_RECEIPTS)
        self.assertEqual(v3.turn_status(self.query)["status"], "UNKNOWN")

    def test_durable_receipt_status_after_bridge_restart(self):
        import tempfile
        from unittest.mock import patch
        from nexus_turn_ledger import TurnLedger
        with tempfile.TemporaryDirectory() as directory:
            ledger = TurnLedger(directory)
            self.assertTrue(ledger.begin(self.id, self.session))
            with patch.object(v3, "TURN_LEDGER", TurnLedger(directory)):
                self.assertEqual(v3.turn_status(self.query), {"status": "FAILED_OR_INTERRUPTED",
                    "scope": "bridge_persistent", "response_recoverable": False})
                self.assertEqual(v3.turn_status({**self.query, "session": str(uuid.uuid4())})["status"], "UNKNOWN")

    def test_recorded_id_is_rejected_before_chat_dispatch(self):
        import tempfile
        from unittest.mock import Mock, patch
        from nexus_turn_ledger import TurnLedger
        handler = Mock()
        handler.path = "/chat"
        handler.auth.return_value = True
        handler.payload.return_value = {**self.query, "prompt": "hello", "history": [],
            "model": "example", "effort": "low", "tier": "default"}
        with tempfile.TemporaryDirectory() as directory:
            ledger = TurnLedger(directory)
            ledger.begin(self.id, self.session)
            ledger.finish(self.id, self.session, "COMPLETED_ON_BRIDGE")
            with patch.object(v3, "TURN_LEDGER", ledger), patch.object(v3, "local_answer") as dispatch:
                v3.Handler.do_POST(handler)
                handler.fixed.assert_called_once_with(409, {"error": "request already recorded or active"})
                dispatch.assert_not_called()
            self.assertTrue(v3.LOCK.acquire(False))
            v3.LOCK.release()

    def test_strict_payload(self):
        for bad in (None, {}, {"id": self.id}, {**self.query, "prompt": "not allowed"},
                    {**self.query, "id": "bad"}, {**self.query, "session": 1}):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                v3.turn_status(bad)

    def test_route_requires_auth_and_does_not_dispatch(self):
        from unittest.mock import Mock, patch
        handler = Mock()
        handler.path = "/chat/status"
        handler.auth.return_value = False
        with patch.object(v3, "turn_status", wraps=v3.turn_status) as status:
            v3.Handler.do_POST(handler)
            handler.fixed.assert_called_once_with(401, {"error": "unauthorized"})
            status.assert_not_called()
            handler.fixed.reset_mock()
            handler.auth.return_value = True
            handler.payload.return_value = self.query
            v3.Handler.do_POST(handler)
            status.assert_called_once_with(self.query)
            handler.fixed.assert_called_once_with(200, {"status": "UNKNOWN",
                "scope": "bridge_process", "response_recoverable": False})
            handler.payload.return_value = {**self.query, "extra": True}
            handler.fixed.reset_mock()
            v3.Handler.do_POST(handler)
            handler.fixed.assert_called_once_with(400, {"error": "invalid status request"})

if __name__=="__main__":unittest.main()
