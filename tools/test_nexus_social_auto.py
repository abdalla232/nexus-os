import unittest
from unittest.mock import patch
from nexus_social_auto import social_links, project, evaluate, official_read, SourceError

MINT="So11111111111111111111111111111111111111112"

def post(pid="123", text=MINT, likes=10, reposts=2, replies=1, quotes=0):
    return {"id":pid,"text":text,"author_id":"456","public_metrics":{
        "like_count":likes,"retweet_count":reposts,"reply_count":replies,"quote_count":quotes}}

class SocialAutoTests(unittest.TestCase):
    def test_metadata_only_typed_links(self):
        self.assertEqual(social_links({"link":{"twitter_username":"@Example","twitter":"https://x.com/Example/status/123?s=20"}}),
                         {"handle":"example","post_id":"123","post_handle":"example"})
        for value in ("https://x.com.evil.example/a/status/123","http://x.com/a/status/123","https://x.com@evil.example/a/status/123","https://x.com/a/status/123/extra"):
            self.assertEqual(social_links({"link":{"twitter":value}}),{})
    def test_exact_mint_and_link_not_endorsement(self):
        self.assertIsNone(project([post(text="unrelated")],MINT))
        linked=project([post(text="unrelated")],MINT,"123")
        self.assertEqual(evaluate(linked)["reason"],"LINK_NOT_CORROBORATED")
        self.assertIsNone(project([post(pid="999")],MINT,"123"))
    def test_two_samples_and_weak(self):
        first=project([post()],MINT)
        self.assertEqual(evaluate(first)["interest"],"OBSERVING")
        self.assertEqual(evaluate(first,first,60)["interest"],"WEAK_OBSERVED")
        later=project([post(likes=20,reposts=4)],MINT)
        result=evaluate(later,first,60)
        self.assertEqual(result["interest"],"ACTIVE")
        self.assertEqual(result["interactions_per_minute"],12)
        self.assertFalse(result["organic_verified"])
    def test_missing_and_decreasing_metrics(self):
        first=project([post()],MINT)
        raw=post()
        del raw["public_metrics"]["reply_count"]
        self.assertEqual(evaluate(project([raw],MINT),first,60)["reason"],"MISSING_METRICS")
        self.assertEqual(evaluate(project([post(likes=1)],MINT),first,60)["reason"],"COUNTER_DECREASE")
        self.assertEqual(evaluate(first,first,5)["interest"],"OBSERVING")
    def test_no_credential_no_network(self):
        with patch.dict("os.environ",{"NEXUS_X_BEARER_TOKEN":""}),patch("nexus_social_auto.http.client.HTTPSConnection") as conn:
            with self.assertRaisesRegex(SourceError,"AUTHORIZED_SOURCE_REQUIRED"):
                official_read(MINT)
            conn.assert_not_called()

if __name__=="__main__":
    unittest.main()
