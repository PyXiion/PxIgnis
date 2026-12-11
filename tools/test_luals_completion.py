#!/usr/bin/env python3
"""Check semantic completion using a real LuaLS process, not a text scan."""
from pathlib import Path
from queue import Queue
import argparse
import json
import shutil
import subprocess
import tempfile
import threading
import time

REPO = Path(__file__).resolve().parents[1]
SOURCE = [
    'local w = assert(mc.world("overworld"))',
    'local _ = w:getBlo',
    'local d = require("core:display")',
    'local _ = d.time',
    'local r = require("core:ref")',
    'local _ = r.co',
    'local maps = require("ext:mapcanvas")',
    'local _ = maps.rg',
    'local usermod = require("ide_probe_plain")',
    'local _ = usermod.customCo',
]
EXPECTED = {1: 'getBlock', 3: 'timeline', 5: 'computed', 7: 'rgb', 9: 'customCompletion'}


def check(executable, workspace, logs, expected, source):
    messages = Queue()
    uri = (workspace / 'ide_probe_ignis.lua').as_uri()
    with subprocess.Popen(
        [executable, f'--logpath={logs}', f'--metapath={logs / "meta"}'],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
    ) as proc:
        def read():
            while True:
                header = proc.stdout.readline()
                if not header:
                    return
                if header.lower().startswith(b'content-length:'):
                    length = int(header.split(b':', 1)[1])
                    while proc.stdout.readline().strip():
                        pass
                    messages.put(json.loads(proc.stdout.read(length)))

        def send(method, params, request_id=None):
            wire = {'jsonrpc': '2.0', 'method': method, 'params': params}
            if request_id is not None:
                wire['id'] = request_id
            body = json.dumps(wire).encode('utf-8')
            proc.stdin.write(f'Content-Length: {len(body)}\r\n\r\n'.encode() + body)
            proc.stdin.flush()

        def receive(request_id, timeout=20):
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                response = messages.get(timeout=max(.1, deadline - time.monotonic()))
                if response.get('id') == request_id:
                    if 'error' in response:
                        raise RuntimeError(response['error'])
                    return response.get('result')
            raise RuntimeError(f'LuaLS did not respond to {request_id}')

        threading.Thread(target=read, daemon=True).start()
        try:
            # Test fixture opts in to loading this repository's known resolver.
            send('initialize', {'processId': None, 'rootUri': workspace.as_uri(), 'capabilities': {},
                                'initializationOptions': {'trustByClient': True}}, 1)
            receive(1)
            send('initialized', {})
            send('textDocument/didOpen', {'textDocument': {
                'uri': uri, 'languageId': 'lua', 'version': 1, 'text': '\n'.join(source) + '\n',
            }})
            deadline = time.monotonic() + 30
            pending = dict(expected)
            request_id = 1
            while pending and time.monotonic() < deadline:
                for line, name in list(pending.items()):
                    request_id += 1
                    send('textDocument/completion', {'textDocument': {'uri': uri},
                         'position': {'line': line, 'character': len(source[line])}}, request_id)
                    result = receive(request_id)
                    items = result.get('items', []) if isinstance(result, dict) else result or []
                    if any(item['label'].split('(', 1)[0] == name and item.get('kind') in (2, 3)
                           for item in items):
                        del pending[line]
                if pending:
                    time.sleep(.4)
            assert not pending, f'missing semantic completion in {workspace}: {pending}'
            print(f'{workspace.name}: {", ".join(expected.values())}')
        finally:
            proc.terminate()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lua-language-server', default='lua-language-server')
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix='pxignis-luals-') as tmp:
        tmp = Path(tmp)
        # Copy only the inputs normally discovered by the editor, leaving the checkout untouched.
        root = tmp / 'repository'
        root.mkdir()
        shutil.copy(REPO / '.luarc.jsonc', root)
        shutil.copytree(REPO / 'lua-types', root / 'lua-types')
        for name in ('mapcanvas', 'voice'):
            rel = Path('plugins') / name / 'src/main/resources/lua-types'
            shutil.copytree(REPO / rel, root / rel)
        (root / 'ide_probe_plain.lua').write_text('return { customCompletion = function() end }\n')
        check(args.lua_language_server, root, tmp / 'repo-logs', EXPECTED, SOURCE)

        installed = tmp / 'config' / 'ignis'
        installed.mkdir(parents=True)
        shutil.copytree(root / 'lua-types', installed / '.types')
        shutil.copytree(root / 'plugins/mapcanvas/src/main/resources/lua-types',
                        installed / '.types/plugins/mapcanvas')
        config_file = REPO / 'src/main/java/ru/pyxiion/ignis/runtime/EditorSupport.kt'
        config = config_file.read_text().split('val LUARC = """', 1)[1].split('"""', 1)[0]
        config = config.replace('$TYPES_DIR', '.types').replace("${'$'}schema", '$schema')
        (installed / '.luarc.json').write_text(json.dumps(json.loads(config)))
        shutil.copy(root / 'ide_probe_plain.lua', installed)
        check(args.lua_language_server, installed, tmp / 'server-logs', EXPECTED, SOURCE)


if __name__ == '__main__':
    main()
