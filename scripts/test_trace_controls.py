import io
import json
import unittest
from trace_controls import controls, first_success


class ControlsTest(unittest.TestCase):
    def test_retry_and_fixed_history(self):
        ctx = {'player_message': '怎么驯服？', 'pinned_target': 'dmr:dragon',
               'tool_context': 'prefetch', 'knowledge_evidence': 'evidence'}
        history = [{'role': 'assistant', 'content': '龙'}]
        messages = history + [{'role': 'user', 'content': json.dumps(ctx)}]
        for route in ('/responses', '/chat/completions'):
            field = 'input' if route == '/responses' else 'messages'
            payload = {'model': 'test', 'tools': [{}], 'tool_choice': 'auto', 'include': ['x'], field: messages}
            if route == '/responses':
                payload['instructions'] = 'persona'
            else:
                payload[field] = [{'role': 'system', 'content': 'persona'}] + messages
            src = '## Turn 2: test\n### Model exchange (redacted)\n'
            for status in (400, 200):
                body = '{}' if status == 400 else json.dumps(payload)
                src += f'```text\nRound 1 · POST {route} bytes=123\n{body}\n```\n```text\nRound 1 · HTTP {status}\n```\n'
            with self.assertRaises(ValueError):
                first_success(io.StringIO(src), 1)
            cases = controls(*first_success(io.StringIO(src), 2))
            self.assertEqual(cases['A'][field], history + [{'role': 'user', 'content': ctx['player_message']}])
            self.assertNotIn('persona', str(cases['A']))
            self.assertIn('persona', str(cases['B']))
            self.assertNotIn('dragon', str(cases['B']))
            self.assertIn('dragon', str(cases['C']))
            for key in ('prefetch', 'evidence', 'tools', 'tool_choice', 'include'):
                self.assertNotIn(key, str(cases))
