# SPDX-License-Identifier: GPL-3.0-or-later
"""Synthetic, ephemeral data. Bind to the runner's loopback only."""
import os, sys, tempfile
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'nas'))
import server
class Local(server.Server):
    def verify_request(self, request, address):
        return address[0] == '127.0.0.1' and self.slots.acquire(blocking=False)
data = Path(os.environ['RUNNER_TEMP'])/'emulator-nas'
os.umask(0o077)
auth = server.setup(data, '10.0.2.2', 18443)
with Local(('127.0.0.1', 18443), data, auth) as http:
    snap = b'# Rime user dictionary\n#@/db_name\twanxiang_lite\n#@/user_id\tdesktop\ntest \tdesktop\tc=1\n'
    assert http.store.accept('pc', 'phone', snap) == 200
    (data/'test-ready').touch()
    http.serve_forever()
