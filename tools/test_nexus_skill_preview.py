import hashlib
import unittest

from nexus_skill_preview import MAX_BYTES, NoRedirect, parse_source, preview

URL = "https://github.com/example/project/blob/" + "a" * 40 + "/.agents/skills/demo/SKILL.md"
RAW = b"---\nname: demo\ndescription: Review a project\n---\nRead the selected reference.\n"


class PreviewTests(unittest.TestCase):
    def test_pinned_source(self):
        self.assertEqual(parse_source(URL), URL.replace("github.com", "raw.githubusercontent.com").replace("/blob/", "/"))

    def test_bad_sources(self):
        for url in (None, URL.replace("a" * 40, "main"), URL.replace("github.com", "github.com.evil.example"),
                    URL.replace("/.agents/", "/../"), URL.replace("/.agents/", "/%2e%2e/"),
                    URL.replace("https:", "http:"), URL + "?token=x",
                    URL.replace("github.com/", "github.com:443/"), URL.replace("github.com/", "user@github.com/"),
                    URL.replace("SKILL.md", "run.sh")):
            with self.subTest(url=url), self.assertRaises(ValueError):
                parse_source(url)

    def test_preview_exact_content_and_digest(self):
        row = preview(URL, lambda _: RAW)
        self.assertEqual(row["content"].encode(), RAW)
        self.assertEqual(row["sha256"], hashlib.sha256(RAW).hexdigest())
        self.assertEqual(row["name"], "demo")
        self.assertEqual(row["mode"], "INSTRUCTIONS_ONLY")
        self.assertEqual(row["source"], URL)

    def test_bad_content(self):
        for raw in (b"", b"x" * (MAX_BYTES + 1), b"\xff", b"---\nname: demo\n---\n",
                    b"---\nname: ../x\ndescription: hello\n---\n", RAW + b"\x00",
                    b"---\nname: demo\nname: other\ndescription: hello\n---\n"):
            with self.subTest(raw=raw[:100]), self.assertRaises(ValueError):
                preview(URL, lambda _: raw)

    def test_redirect_refused(self):
        with self.assertRaises(ValueError):
            NoRedirect().redirect_request(None, None, 302, "", {}, "http://127.0.0.1/")

    def test_no_fetch_for_invalid_source(self):
        def forbidden(_):
            self.fail("Invalid source should never reach network")
        with self.assertRaises(ValueError):
            preview("https://example.com/skill", forbidden)


if __name__ == "__main__":
    unittest.main()
