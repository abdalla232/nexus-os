import unittest
from unittest.mock import patch
from nexus_social_auto import social_links, project, evaluate, official_read, SourceError, anything_read, public_count, kol_evidence, participant_summary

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

class AnythingSourceTests(unittest.TestCase):
    def test_requires_authorized_known_post(self):
        with patch.dict("os.environ",{"NEXUS_X_ANYTHING_AUTHORIZED":"0"}),patch("nexus_api.read_x") as read:
            with self.assertRaisesRegex(SourceError,"AUTHORIZED_SOURCE_REQUIRED"):
                anything_read(MINT,"123")
            read.assert_not_called()
        with patch.dict("os.environ",{"NEXUS_X_ANYTHING_AUTHORIZED":"1"}),patch("nexus_api.read_x") as read:
            with self.assertRaisesRegex(SourceError,"LINKED_POST_REQUIRED"):
                anything_read(MINT,None)
            read.assert_not_called()

    def test_author_profile_and_missing_quote_counts(self):
        tweet={"screen_name":"Example","text":MINT,"likes":"12","reposts":"2","replies":"1"}
        user={"rest_id":"456","core":{"screen_name":"Example"},"privacy":{"protected":False},
              "verification":{"is_blue_verified":True},"relationship_counts":{"followers":500}}
        with patch.dict("os.environ",{"NEXUS_X_ANYTHING_AUTHORIZED":"1"}),patch("nexus_api.read_x",side_effect=[tweet,user]) as read:
            current=project(anything_read(MINT,"123",profile=True),MINT,"123")
        self.assertEqual(current["author_profile"]["verification"],"BLUE_REPORTED")
        self.assertEqual(current["sample_verified_authors"],1)
        self.assertIsNone(current["metrics"]["quote_count"])
        self.assertEqual(evaluate(current,current,60)["interest"],"WEAK_OBSERVED")
        self.assertEqual(read.call_count,2)

    def test_rounded_counts_not_exact(self):
        self.assertIsNone(public_count("1.2K"))
        self.assertEqual(public_count("1,234"),1234)
        self.assertIsNone(public_count(True))

    def test_kol_match_is_not_identity_proof(self):
        rows=[{"address":MINT,"wallet":MINT,"side":"buy","timestamp":1000,"reported_x_handle":"example"},
              {"address":MINT,"wallet":MINT,"side":"buy","timestamp":1001,"reported_x_handle":"example"}]
        result=kol_evidence(rows,MINT,"example",1010)
        self.assertEqual(result["unique_buy_wallets"],1)
        self.assertTrue(result["author_handle_match"])
        self.assertFalse(result["identity_verified"])
        self.assertEqual(kol_evidence(None,MINT,"example",1010)["state"],"UNKNOWN")

    def test_participant_sample_not_full_audience(self):
        users=[{"id":"123","username":"Example","verified":True},
               {"id":"123","username":"Example","verified":True},
               {"id":"456","username":"Other","verified":False},
               {"id":"789","username":"Unknown"}]
        feed=[{"address":MINT,"timestamp":1000,"reported_x_handle":"example"}]
        out=participant_summary(users,feed,MINT,1010)
        self.assertEqual(out["sample_reposters"],3)
        self.assertEqual(out["verified_reposters"],1)
        self.assertEqual(out["verification_unknown"],1)
        self.assertEqual(out["verified_kol_handle_matches"],1)
        self.assertFalse(out["human_verified"])
        self.assertEqual(participant_summary(None,feed,MINT,1010)["state"],"UNKNOWN")

if __name__=="__main__":
    unittest.main()
