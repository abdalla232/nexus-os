import json
import sqlite3
import tempfile
import threading
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

from nexus_api import ApiUnavailable, x_operation
from nexus_social import SocialEngine, target_for, project

MINT="So11111111111111111111111111111111111111112"
LINK="https://x.com/nasa/status/1234567890123456789"
POST={"text":"Example "+MINT,"screen_name":"@NASA","likes":"1.2K","reposts":"34","replies":"7","created_at":"Dec 4","secret":"not returned"}

class SocialTests(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path=Path(temp.name)/"social.sqlite3"
        self.guard=Mock()
        self.guard.lock=threading.RLock()
        self.guard.snapshot.return_value={"ready":True,"paused":False}
        self.read=Mock(return_value=POST)
        self.engine=SocialEngine(threading.Lock(),self.guard,self.path,self.read,enabled=True)
        self.body={"mint":MINT,"link":LINK,"operation":"getTweet","approved":True}
        gate=patch("nexus_social.job_gate",return_value=True)
        gate.start();self.addCleanup(gate.stop)

    def test_exact_operation_and_target(self):
        self.assertEqual(target_for(LINK+"?s=20","getTweet"),("1234567890123456789","nasa"))
        self.assertEqual(x_operation("getTweet","1234567890123456789"),
                         {"site":"x","op":"getTweet","args":{"tweetId":"1234567890123456789"},"maxTier":1})
        for bad in ("http://x.com/nasa/status/1","https://x.com.evil.com/nasa/status/1",
                    "https://x.com@evil.com/nasa/status/1","https://x.com/nasa/status/1/extra"):
            with self.assertRaises(ValueError):target_for(bad,"getTweet")
        with self.assertRaises(ApiUnavailable):x_operation("getTweet","https://example.com")
        with self.assertRaises(ApiUnavailable):x_operation("post","nasa")

    def test_projection_preserves_labels_and_unknown(self):
        data=project("getTweet",POST,"nasa",MINT)
        self.assertEqual(data["likes_display"],"1.2K")
        self.assertTrue(data["mint_literal_in_text"])
        self.assertNotIn("secret",data)
        self.assertEqual(data["association"],"OWNER_SUPPLIED_LINK_NOT_VERIFIED")
        with self.assertRaises(ApiUnavailable):project("getTweet",POST,"other",MINT)

    def test_profile_projection_and_privacy(self):
        user={"core":{"screen_name":"NASA","created_at_ms":1000000000000},
              "relationship_counts":{"followers":123,"following":4},
              "privacy":{"protected":False},"tweet_counts":{"tweets":99}}
        data=project("getUser",user,"nasa",MINT)
        self.assertEqual(data["followers"],123)
        user["privacy"]["protected"]=True
        with self.assertRaises(ApiUnavailable):project("getUser",user,"nasa",MINT)
        p=project("getProfile",{"columns":["screen_name","bio"],"rows":[["nasa","Public profile"]]},"nasa",MINT)
        self.assertEqual(p["bio"],"Public profile")

    def test_approval_and_guardian(self):
        with self.assertRaises(ValueError):self.engine.query(dict(self.body,approved=False))
        self.guard.snapshot.return_value={"ready":True,"paused":True}
        self.assertEqual(self.engine.query(self.body)[0],409)
        self.read.assert_not_called()
        self.assertFalse(self.path.exists())

    def test_market_busy_and_cooldown(self):
        self.engine.research_idle=lambda:False
        self.assertEqual(self.engine.query(self.body)[1]["error"],"SOCIAL_PAUSE_MARKET_FIRST")
        self.read.assert_not_called()
        self.engine.research_idle=lambda:True
        self.assertEqual(self.engine.query(self.body)[0],200)
        self.assertEqual(self.engine.query(self.body)[0],429)
        self.assertEqual(self.read.call_count,1)

    def test_history_and_no_raw_content_persisted(self):
        code,first=self.engine.query(self.body)
        self.assertEqual(code,200)
        self.assertIsNone(first["previous"])
        self.engine.last=None
        self.read.return_value=dict(POST,likes="1.3K")
        code,second=self.engine.query(self.body)
        self.assertEqual(code,200)
        self.assertEqual(second["previous"]["evidence"]["likes_display"],"1.2K")
        with sqlite3.connect(self.path) as db:
            rows=db.execute("SELECT evidence FROM snapshots").fetchall()
        self.assertEqual(len(rows),2)
        for row in rows:
            self.assertNotIn("text",json.loads(row[0]))
            self.assertNotIn("secret",json.loads(row[0]))

    def test_post_read_pause_blocks_storage(self):
        def read(*args):
            self.guard.snapshot.return_value={"ready":True,"paused":True}
            return POST
        self.engine.read=read
        self.assertEqual(self.engine.query(self.body)[0],409)
        self.assertFalse(self.path.exists())

if __name__=="__main__":
    unittest.main()
