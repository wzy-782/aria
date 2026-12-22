"""Prepare redacted A/B/C inputs for one recorded D turn. No network or file writes."""
import argparse
import json
from pathlib import Path
import re


def first_success(lines, turn):
    # Only parse trace events inside their own Markdown fences, not quoted player text.
    selected = exchange = False
    pending = None
    for line in lines:
        line = line.rstrip('\r\n')
        if line.startswith('## Turn '):
            selected = line.startswith(f'## Turn {turn}:')
            exchange = False
            pending = None
        if line.startswith('### '):
            exchange = line.startswith('### Model exchange ')
        if not re.fullmatch(r'`{3,}text', line):
            continue
        fence = line[:-4]
        block = []
        for part in lines:
            if part.rstrip('\r\n') == fence:
                break
            block.append(part)
        else:
            raise ValueError('Incomplete trace fence')
        if not selected or not exchange or not block:
            continue
        event = block[0].strip()
        if event.startswith('Round 1 · POST '):
            pending = (event.split()[4], ''.join(block[1:]))
        elif event.startswith('Round 1 · HTTP '):
            if pending and event.endswith(' 200'):
                return pending[0], json.loads(pending[1])
            pending = None
    raise ValueError('No successful first-round wire request for this turn')


def controls(route, payload):
    field = {'/responses': 'input', '/chat/completions': 'messages'}[route]
    messages = payload[field]
    if messages[-1].get('role') != 'user' or any(m.get('role') not in ('system', 'user', 'assistant')
                                                or 'tool_calls' in m for m in messages):
        raise ValueError('Expected initial dialogue request, not a tool replay')
    context = json.loads(messages[-1]['content'])
    question = context['player_message']
    if 'planning_context' in context:
        raise ValueError('Use an ordinary Q&A turn, not planning')
    for key in ('knowledge_evidence', 'tool_context'):
        context.pop(key, None)
    base = {k: v for k, v in payload.items() if k not in ('tools', 'tool_choice', 'include')}
    # Fixed prior turns across groups isolate a single follow-up, not free-running conversation drift.
    b = {**base, field: messages[:-1] + [{'role': 'user', 'content': question}]}
    a = {**b, field: [m for m in b[field] if m['role'] != 'system']}
    a.pop('instructions', None)
    c = {**base, field: messages[:-1] + [{'role': 'user', 'content': json.dumps(context, ensure_ascii=False)}]}
    return {'route': route, 'A': a, 'B': b, 'C': c}


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('trace', type=Path)
    parser.add_argument('turn', type=int, help='1-based Turn number in the export')
    args = parser.parse_args()
    try:
        with args.trace.open(encoding='utf-8') as stream:
            print(json.dumps(controls(*first_success(stream, args.turn)), ensure_ascii=False, indent=2))
    except (ValueError, KeyError, IndexError, TypeError, AttributeError, OSError) as error:
        parser.error(f'Cannot prepare controls ({type(error).__name__}); check trace mode, turn and format')
