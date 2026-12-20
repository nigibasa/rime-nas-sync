# SPDX-License-Identifier: GPL-3.0-or-later
"""Local-only integration tests. No production data, credentials or network."""
import base64
from concurrent.futures import ThreadPoolExecutor
import hashlib
import http.client
import json
from pathlib import Path
import ssl
import tempfile
import threading
import unittest

import server


class TestServer(server.Server):
    def verify_request(self, request, address):
        return address[0] == "127.0.0.1" and self.slots.acquire(blocking=False)


def snapshot(user, count=1, sample="sample"):
    header = "# Rime user dictionary\n#@/db_name\twanxiang_lite\n#@/user_id\t" + user + "\n"
    return (header + "".join(f"a \t{sample}{i}\tc=1\n" for i in range(count))).encode()


class TransportTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.temp.cleanup)
        cls.root = Path(cls.temp.name)
        cls.host = "127.0.0.1"
        cls.auth = server.setup(cls.root, cls.host, 18443)
        cls.api = TestServer((cls.host, 0), cls.root, cls.auth)
        cls.addClassCleanup(cls.api.server_close)
        cls.thread = threading.Thread(target=cls.api.serve_forever, daemon=True)
        cls.thread.start()
        cls.addClassCleanup(cls.api.shutdown)
        cls.profiles = {}
        for role in server.ROLES:
            path = cls.root / "pairing" / (role + ".rimepair")
            cls.profiles[role] = json.loads(path.read_text(encoding="utf8"))

    def setUp(self):
        self.temp_store = tempfile.TemporaryDirectory(dir=self.root)
        self.addCleanup(self.temp_store.cleanup)
        self.api.store = server.Snapshots(Path(self.temp_store.name))

    def exchange(self, role, data=None, path="/v1/lexicon", token=None):
        info = self.profiles[role]
        cert = base64.b64decode(info["certificate"], validate=True)
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        tls.load_verify_locations(cadata=ssl.DER_cert_to_PEM_cert(cert))
        c = http.client.HTTPSConnection(self.host, self.api.server_port, context=tls, timeout=5)
        try:
            c.connect()
            self.assertTrue(c.sock.getpeercert(binary_form=True) == cert)
            auth = "Bearer " + (info["token"] if token is None else token)
            c.request("GET" if data is None else "PUT", path, data, {"Authorization": auth})
            res = c.getresponse()
            return res.status, res.read()
        finally:
            c.close()

    def test_bootstrap(self):
        self.assertTrue(self.profiles["pc"]["token"] != self.profiles["phone"]["token"])
        for role, p in self.profiles.items():
            self.assertEqual((p["role"], p["version"], p["dictionary"]), (role, 1, "wanxiang_lite"))
            self.assertTrue(len(p["token"]) == 64)
        self.assertTrue(server.setup(self.root, self.host, 18443) == self.auth)
        with self.assertRaises(ValueError):
            server.setup(self.root, self.host, 18444)

    def test_bidirectional(self):
        pc, phone = snapshot("pc-fixture", sample="甲"), snapshot("phone-fixture", sample="乙")
        self.assertEqual(self.exchange("phone"), (204, b""))
        self.assertEqual(self.exchange("pc", pc), (200, hashlib.sha256(pc).hexdigest().encode()))
        self.assertEqual(self.exchange("pc"), (204, b""))
        self.assertEqual(self.exchange("phone"), (200, pc))
        self.assertEqual(self.exchange("phone", phone), (200, hashlib.sha256(phone).hexdigest().encode()))
        self.assertEqual(self.exchange("pc"), (200, phone))
        self.assertEqual(self.exchange("phone"), (200, pc))

    def test_reject_invalid_input(self):
        data = snapshot("fixture")
        self.assertEqual(self.exchange("pc", data, token="wrong")[0], 403)
        self.assertEqual(self.exchange("pc", path="/other")[0], 403)
        for invalid in [snapshot(".."), snapshot("CON"), data[:-1], data + b"\0",
                        data.replace(b"wanxiang_lite", b"other_database"),
                        data + b"#@/user_id\ttest\n", data + b"\xff"]:
            self.assertEqual(self.exchange("pc", invalid)[0], 422)
        self.assertEqual(self.exchange("phone"), (204, b""))

    def test_protection_and_history(self):
        data = snapshot("first", 200)
        self.assertEqual(self.exchange("pc", data)[0], 200)
        self.assertEqual(self.exchange("pc", snapshot("first", 90))[0], 409)
        self.assertEqual(self.exchange("pc", snapshot("different", 200))[0], 409)
        self.assertEqual(self.exchange("phone", snapshot("first"))[0], 409)
        self.assertEqual(self.exchange("phone"), (200, data))
        for n in range(201, 220):
            self.assertEqual(self.exchange("pc", snapshot("first", n))[0], 200)
        self.assertEqual(self.exchange("pc", snapshot("first", 219))[0], 200)
        history = self.api.store.root / "history"
        self.assertEqual(len(list(history.glob("pc-*.bak"))), 14)
        self.assertEqual(self.exchange("phone"), (200, snapshot("first", 219)))

    def test_simultaneous_uploads(self):
        crlf = snapshot("pc-test").replace(b"\n", b"\r\n")
        phone = snapshot("phone-test")
        with ThreadPoolExecutor(max_workers=2) as pool:
            replies = list(pool.map(self.exchange, ["pc", "phone"], [crlf, phone]))
        self.assertEqual([s for s, _ in replies], [200, 200])
        self.assertEqual(self.exchange("phone"), (200, crlf))
        self.assertEqual(self.exchange("pc"), (200, phone))

    def test_rotate_and_remove_pairing(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            first = server.setup(root, self.host, 18443)
            old_cert = (root / "private/server.crt").read_bytes()
            for p in (root / "pairing").glob("*.rimepair"):
                p.unlink()
            self.assertTrue(server.setup(root, self.host, 18443) == first)
            self.assertFalse(any((root / "pairing").iterdir()))
            second = server.setup(root, self.host, 18443, rotate=True)
            self.assertTrue(all(first[k] != second[k] for k in first))
            self.assertTrue((root / "private/server.crt").read_bytes() != old_cert)

    def test_address_restriction(self):
        self.assertTrue(server.private("10.0.0.2"))
        self.assertTrue(server.private("172.20.0.4"))
        self.assertFalse(server.private("127.0.0.1"))
        self.assertFalse(server.private("203.0.113.1"))
        self.assertFalse(server.private("0.0.0.0"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
