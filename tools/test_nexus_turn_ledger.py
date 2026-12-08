import json
import tempfile
import unittest
import uuid
from pathlib import Path
from unittest.mock import patch
from nexus_turn_ledger import TurnLedger, LIMIT


def uid():
    return str(uuid.uuid4())


class ReceiptTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.directory = Path(self.tmp.name)
        self.ledger = TurnLedger(self.directory)
        self.id, self.session = uid(), uid()

    def test_completed_survives_restart(self):
        self.assertTrue(self.ledger.begin(self.id, self.session))
        self.ledger.finish(self.id, self.session, "COMPLETED_ON_BRIDGE")
        reopened = TurnLedger(self.directory)
        self.assertEqual(reopened.status(self.id, self.session), "COMPLETED_ON_BRIDGE")
        self.assertEqual(reopened.status(self.id, uid()), "UNKNOWN")
        self.assertFalse(reopened.begin(self.id, uid()))

    def test_interruption_never_replays(self):
        self.assertTrue(self.ledger.begin(self.id, self.session))
        self.assertFalse(self.ledger.begin(uid(), self.session))
        reopened = TurnLedger(self.directory)
        self.assertEqual(reopened.status(self.id, self.session), "FAILED_OR_INTERRUPTED")
        self.assertFalse(reopened.begin(self.id, self.session))
        self.assertTrue(reopened.begin(uid(), self.session))

    def test_bounded_and_private(self):
        self.ledger.begin(self.id, self.session)
        self.ledger.finish(self.id, self.session, "STOPPED_ON_BRIDGE")
        for _ in range(LIMIT):
            key = uid()
            self.assertTrue(self.ledger.begin(key, self.session))
            self.ledger.finish(key, self.session, "FAILED_OR_INTERRUPTED")
        data = json.loads(self.ledger.path.read_text())
        self.assertEqual(len(data["rows"]), LIMIT)
        self.assertEqual(self.ledger.status(self.id, self.session), "UNKNOWN")
        self.assertEqual(self.ledger.path.stat().st_mode & 0o777, 0o600)
        self.assertEqual(set(data["rows"][0]), {"id", "session", "status"})

    def test_failed_begin_blocks_dispatch(self):
        with patch("nexus_turn_ledger.os.replace", side_effect=OSError("disk")):
            with self.assertRaises(OSError):
                self.ledger.begin(self.id, self.session)
        self.assertTrue(self.ledger.failed)
        with self.assertRaises(RuntimeError):
            self.ledger.begin(uid(), self.session)
        self.assertEqual(TurnLedger(self.directory).status(self.id, self.session), "UNKNOWN")

    def test_failed_finish_recovers_conservatively(self):
        self.ledger.begin(self.id, self.session)
        with patch("nexus_turn_ledger.os.replace", side_effect=OSError("disk")):
            with self.assertRaises(OSError):
                self.ledger.finish(self.id, self.session, "COMPLETED_ON_BRIDGE")
        self.assertEqual(self.ledger.status(self.id, self.session), "UNKNOWN")
        self.assertEqual(TurnLedger(self.directory).status(self.id, self.session), "FAILED_OR_INTERRUPTED")

    def test_corruption_and_symlink_rejected(self):
        self.ledger.path.write_text("bad")
        with self.assertRaises(ValueError):
            TurnLedger(self.directory)
        self.assertEqual(self.ledger.path.read_text(), "bad")
        self.ledger.path.unlink()
        self.ledger.path.symlink_to(self.directory / "missing")
        with self.assertRaises(ValueError):
            TurnLedger(self.directory)

    def test_invalid_identity_and_transition(self):
        with self.assertRaises(ValueError):
            self.ledger.begin("bad", self.session)
        self.ledger.begin(self.id, self.session)
        with self.assertRaises(ValueError):
            self.ledger.finish(self.id, uid(), "STOPPED_ON_BRIDGE")
        with self.assertRaises(ValueError):
            self.ledger.finish(self.id, self.session, "RUNNING")
        self.assertEqual(self.ledger.status(self.id, self.session), "RUNNING")


if __name__ == "__main__":
    unittest.main()
