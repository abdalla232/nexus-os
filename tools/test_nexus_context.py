import copy
import json
import unittest
from nexus_context import restore, Metrics


def history():
    return [{'user': 'طلب '+str(i), 'assistant': str(i)+'ع'*7000} for i in range(8)]


def decode(prompt):
    return json.loads(prompt.split('\n', 1)[1].rsplit('\nCurrent user message:\n', 1)[0])


class ContextTests(unittest.TestCase):
    def test_disabled_preserves_baseline(self):
        h = history()
        p, s = restore(h, 'now')
        self.assertEqual(decode(p), h)
        self.assertEqual(s['saved_bytes'], 0)

    def test_small_history_unchanged(self):
        h = [{'user': 'x', 'assistant': 'y'}]
        p, s = restore(h, 'now', optimize=True)
        self.assertEqual(decode(p), h)
        self.assertEqual(s['mode'], 'FULL')

    def test_recent_and_user_text_exact(self):
        h = history()
        original = copy.deepcopy(h)
        current = 'current\nطلب جديد'
        p, s = restore(h, current, optimize=True)
        rows = decode(p)['turns']
        self.assertEqual(rows[-3:], h[-3:])
        self.assertEqual([r['user'] for r in rows], [r['user'] for r in h])
        self.assertTrue(p.endswith(current))
        self.assertEqual(h, original)
        self.assertEqual(s['excerpted_turns'], 5)
        self.assertEqual(rows[0]['assistant_omitted_chars'], 5801)

    def test_actual_byte_counts(self):
        h = history()
        p, s = restore(h, 'now', optimize=True)
        raw = p.split('\n', 1)[1].rsplit('\nCurrent user message:\n', 1)[0]
        self.assertEqual(s['sent_bytes'], len(raw.encode('utf-8')))
        self.assertEqual(s['original_bytes'], len(json.dumps(h, ensure_ascii=False).encode('utf-8')))
        self.assertGreater(s['saved_bytes'], 0)

    def test_recent_only_never_truncated(self):
        h = history()[:3]
        p, s = restore(h, 'now', optimize=True)
        self.assertEqual(decode(p), h)
        self.assertEqual(s['mode'], 'FULL')

    def test_metrics_bounded_and_no_text(self):
        m = Metrics()
        self.assertEqual(m.snapshot()['samples'], 0)
        _, s = restore(history(), 'secret', optimize=True)
        for _ in range(40):
            m.record(s)
        r = m.snapshot()
        self.assertEqual(r['samples'], 32)
        self.assertEqual(r['saved_bytes'], 32*s['saved_bytes'])
        self.assertNotIn('secret', json.dumps(r))


if __name__ == '__main__':
    unittest.main()
