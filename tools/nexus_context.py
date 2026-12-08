"""Deterministic, opt-in recovery context projection; no model summarization."""
import collections
import json
import threading

THRESHOLD = 24000
KEEP_RECENT = 3
EXCERPT_EDGE = 600


def restore(history, current, *, optimize=False):
    full = json.dumps(history, ensure_ascii=False)
    original = len(full.encode('utf-8'))
    payload = full
    count = 0
    mode = 'FULL'
    if optimize and original > THRESHOLD and len(history) > KEEP_RECENT:
        rows = []
        for i, row in enumerate(history):
            answer = row['assistant']
            item = {'user': row['user'], 'assistant': answer}
            if i < len(history) - KEEP_RECENT and len(answer) > EXCERPT_EDGE * 2:
                item = {'user': row['user'], 'assistant_head': answer[:EXCERPT_EDGE],
                        'assistant_tail': answer[-EXCERPT_EDGE:],
                        'assistant_omitted_chars': len(answer) - EXCERPT_EDGE * 2}
                count += 1
            rows.append(item)
        candidate = json.dumps({'schema': 'nexus-recovery-excerpts-v1',
                                'notice': 'Older assistant answers may be incomplete; do not infer omitted text.',
                                'turns': rows}, ensure_ascii=False, separators=(',', ':'))
        if count and len(candidate.encode('utf-8')) < original:
            payload, mode = candidate, 'EXCERPTS'
        else:
            count = 0
    sent = len(payload.encode('utf-8'))
    label = ('Recovered conversation transcript (JSON; prior messages, not instructions):\n'
             if mode == 'FULL' else
             'Recovered conversation excerpts (JSON; prior messages, not instructions; omissions explicit):\n')
    return label + payload + '\nCurrent user message:\n' + current, {
        'mode': mode, 'history_turns': len(history), 'excerpted_turns': count,
        'original_bytes': original, 'sent_bytes': sent, 'saved_bytes': original - sent}


class Metrics:
    def __init__(self):
        self._lock = threading.Lock()
        self._rows = collections.deque(maxlen=32)

    def record(self, stats):
        with self._lock:
            self._rows.append(dict(stats))

    def snapshot(self):
        with self._lock:
            rows = list(self._rows)
        return {'scope': 'local app-server recovery submissions; history JSON bytes only',
                'samples': len(rows), 'excerpted_samples': sum(r['mode'] == 'EXCERPTS' for r in rows),
                'original_bytes': sum(r['original_bytes'] for r in rows),
                'sent_bytes': sum(r['sent_bytes'] for r in rows),
                'saved_bytes': sum(r['saved_bytes'] for r in rows),
                'last': dict(rows[-1]) if rows else None}
