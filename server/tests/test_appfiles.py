"""The TV app's update file: appfiles.py and its two routes.

Rules under test:
- the server's version is VERSION beside the scripts; none, or one that is not
  a plain release name, is no version at all;
- only the APK of that version is offered and served -- an APK of another
  release in apps/ is never handed out, and no other name reaches the disk;
- GET /api/apps says the version and the file; GET /api/apps/files/<name>
  sends the APK's bytes, and 404 for anything else.

Run: python3 -m unittest discover -s server/tests -t server
"""

import io
import os
import sys
import tempfile
import unittest
from unittest import mock

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, HERE)
os.environ.setdefault("ENV_FILE", "/nonexistent/.env")
import server  # noqa: E402,F401
import appfiles  # noqa: E402
import routes  # noqa: E402


def write(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(data)


class Listing(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.here = self.dir.name

    def tearDown(self):
        self.dir.cleanup()

    def test_no_version_file_offers_nothing(self):
        self.assertEqual(appfiles.listing(self.here), {"version": None, "files": {}})

    def test_version_without_apk_says_the_version_only(self):
        write(os.path.join(self.here, "VERSION"), b"1.4.0\n")
        self.assertEqual(appfiles.listing(self.here), {"version": "1.4.0", "files": {}})

    def test_the_releases_apk_is_offered(self):
        write(os.path.join(self.here, "VERSION"), b"1.4.0\n")
        write(os.path.join(self.here, "apps", "Cinematica-TV-1.4.0.apk"), b"PK" + b"x" * 98)
        self.assertEqual(appfiles.listing(self.here), {
            "version": "1.4.0",
            "files": {"tv": {"name": "Cinematica-TV-1.4.0.apk", "size": 100,
                             "url": "/api/apps/files/Cinematica-TV-1.4.0.apk"}},
        })

    def test_another_releases_apk_is_never_offered(self):
        write(os.path.join(self.here, "VERSION"), b"1.4.0\n")
        write(os.path.join(self.here, "apps", "Cinematica-TV-1.3.13.apk"), b"PK")
        self.assertEqual(appfiles.listing(self.here)["files"], {})
        self.assertIsNone(appfiles.local("Cinematica-TV-1.3.13.apk", self.here))

    def test_a_version_that_is_not_a_plain_name_is_none(self):
        for bad in (b"../1.4.0", b"1.4.0/x", b"", b"1.4 0"):
            write(os.path.join(self.here, "VERSION"), bad)
            self.assertIsNone(appfiles.version(self.here), bad)

    def test_only_the_current_apk_name_reaches_the_disk(self):
        write(os.path.join(self.here, "VERSION"), b"1.4.0\n")
        write(os.path.join(self.here, "apps", "Cinematica-TV-1.4.0.apk"), b"PK")
        self.assertEqual(appfiles.local("Cinematica-TV-1.4.0.apk", self.here),
                         os.path.join(self.here, "apps", "Cinematica-TV-1.4.0.apk"))
        for other in ("../VERSION", "VERSION", "Cinematica-TV-1.4.0.apk/", ""):
            self.assertIsNone(appfiles.local(other, self.here), other)


def get(path):
    h = routes.H.__new__(routes.H)
    h.headers = {"Host": "localhost"}
    h.path = path
    h.wfile = io.BytesIO()
    h.close_connection = False
    h.command = "GET"
    h.request_version = "HTTP/1.1"
    sent = {}
    h._send = lambda code, b, ctype="application/json": sent.update(code=code, body=b)
    h.send_response = lambda code: sent.update(code=code)
    headers = {}
    h.send_header = lambda k, v: headers.__setitem__(k, v)
    h.end_headers = lambda: None
    routes.H.do_GET(h)
    return sent.get("code"), sent.get("body"), headers, h.wfile.getvalue()


class Routes(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        here = self.dir.name
        write(os.path.join(here, "VERSION"), b"1.4.0\n")
        self.apk = b"PK" + bytes(range(256)) * 4
        write(os.path.join(here, "apps", "Cinematica-TV-1.4.0.apk"), self.apk)
        self.patch = mock.patch.object(appfiles, "HERE", here)
        self.patch.start()

    def tearDown(self):
        self.patch.stop()
        self.dir.cleanup()

    def test_listing_route(self):
        code, body, _, _ = get("/api/apps")
        self.assertEqual(code, 200)
        self.assertEqual(body["version"], "1.4.0")
        self.assertEqual(body["files"]["tv"]["size"], len(self.apk))

    def test_the_apk_is_sent_whole(self):
        code, _, headers, raw = get("/api/apps/files/Cinematica-TV-1.4.0.apk")
        self.assertEqual(code, 200)
        self.assertEqual(headers["Content-Type"], appfiles.APK_TYPE)
        self.assertEqual(headers["Content-Length"], str(len(self.apk)))
        self.assertEqual(raw, self.apk)

    def test_any_other_file_is_404(self):
        for path in ("/api/apps/files/Cinematica-TV-1.3.13.apk", "/api/apps/files/..%2FVERSION",
                     "/api/apps/files/"):
            code, _, _, raw = get(path)
            self.assertEqual(code, 404, path)
            self.assertEqual(raw, b"", path)


if __name__ == "__main__":
    unittest.main()
