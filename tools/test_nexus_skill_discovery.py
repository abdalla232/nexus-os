import unittest
from nexus_skill_discovery import discover, repository, MAX_SKILLS

URL = "https://github.com/example/skills"
BASE = "https://api.github.com/repos/example/skills"
COMMIT = "a" * 40
TREE = "b" * 40

def blob(path, mode="100644", kind="blob"):
    return {"path": path, "mode": mode, "type": kind}

def fixture(entries, truncated=False, private=False):
    calls = []
    def fetch(url, deadline):
        calls.append(url)
        if url == BASE:
            return {"private": private, "default_branch": "release/mobile"}
        if url == BASE + "/commits/release%2Fmobile":
            return {"sha": COMMIT, "commit": {"tree": {"sha": TREE}}}
        if url == BASE + "/git/trees/" + TREE + "?recursive=1":
            return {"sha": TREE, "truncated": truncated, "tree": entries}
        raise AssertionError(url)
    return fetch, calls

class DiscoveryTests(unittest.TestCase):
    def test_pinned_order_and_hidden_directory(self):
        fetch, calls = fixture([blob("z/SKILL.md"), blob(".agents/skills/a/SKILL.md"), blob("README.md")])
        row = discover(URL, fetch)
        self.assertEqual(len(calls), 3)
        self.assertEqual(row["commit"], COMMIT)
        self.assertEqual(row["skills"][0]["path"], ".agents/skills/a/SKILL.md")
        self.assertEqual(row["skills"][0]["source"], URL + "/blob/" + COMMIT + "/.agents/skills/a/SKILL.md")
        self.assertFalse(row["partial"])

    def test_skip_untrusted_paths_and_modes(self):
        fetch, _ = fixture([blob("../SKILL.md"), blob("x/SKILL.md", "120000"),
                            blob("a/SKILL.md", "160000", "commit"), blob("good/SKILL.md")])
        row = discover(URL, fetch)
        self.assertEqual(row["skipped"], 3)
        self.assertEqual(len(row["skills"]), 1)

    def test_bounded_and_truncated(self):
        fetch, _ = fixture([blob(f"s{i}/SKILL.md") for i in range(MAX_SKILLS + 1)])
        self.assertEqual(len(discover(URL, fetch)["skills"]), MAX_SKILLS)
        self.assertTrue(discover(URL, fetch)["partial"])
        fetch, _ = fixture([], truncated=True)
        self.assertTrue(discover(URL, fetch)["partial"])

    def test_private_repository(self):
        fetch, calls = fixture([], private=True)
        with self.assertRaises(ValueError):
            discover(URL, fetch)
        self.assertEqual(len(calls), 1)

    def test_bad_sources(self):
        for url in (None, "http://github.com/a/b", "https://github.com.evil/a/b",
                    URL + "/tree/main", URL + "?token=x", URL + ".git", "https://github.com/a/.."):
            with self.subTest(url=url), self.assertRaises(ValueError):
                repository(url)

    def test_wrong_tree_rejected(self):
        fetch, _ = fixture([])
        def bad(url, deadline):
            result = fetch(url, deadline)
            if "/git/trees/" in url:
                result["sha"] = "c" * 40
            return result
        with self.assertRaises(ValueError):
            discover(URL, bad)

if __name__ == "__main__":
    unittest.main()
