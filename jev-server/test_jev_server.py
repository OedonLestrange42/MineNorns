import json
import os
from http.server import BaseHTTPRequestHandler, HTTPServer
import threading
import unittest
from unittest import mock
import urllib.error
import urllib.request

from jev_server import (
    DecisionService,
    LlamaCppBackend,
    MockBackend,
    _urlopen,
    build_prompt,
    create_server,
)


def _request(url: str, method: str = "GET", body: dict | bytes | None = None) -> tuple[int, dict]:
    data = None
    headers = {}
    if isinstance(body, dict):
        data = json.dumps(body).encode("utf-8")
        headers["Content-Type"] = "application/json"
    elif isinstance(body, bytes):
        data = body
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with _urlopen(req, timeout=5) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as err:
        return err.code, json.loads(err.read().decode("utf-8"))


class JevServerTests(unittest.TestCase):
    def test_build_prompt_format_and_newline_cleanup(self):
        prompt = build_prompt("Line 1\nLine 2", "What\nnow?", ["Opt\nOne", "Opt\r\nTwo"])
        expected = (
            "You are a decision function. Read the state, then answer the question "
            "by choosing exactly one option.\n\n"
            "[State]\nLine 1\nLine 2\n\n"
            "[Question]\nWhat now?\n\n"
            "[Options]\nA. Opt One\nB. Opt Two\n\nAnswer:"
        )
        self.assertEqual(prompt, expected)

    def test_validation_errors(self):
        svc = DecisionService(MockBackend())
        with self.assertRaises(ValueError):
            svc.validate({"state": "ok", "question": "q?", "options": ["only one"]})
        with self.assertRaises(ValueError):
            svc.validate({"state": "ok", "question": "q?", "options": [f"o{i}" for i in range(21)]})
        with self.assertRaises(ValueError):
            svc.validate({"state": "ok", "question": "q?", "options": ["same", " same "]})
        with self.assertRaises(ValueError):
            svc.validate({"state": "ok", "question": "q?", "options": ["", "b"]})
        with self.assertRaises(ValueError):
            svc.validate({"state": "ok", "question": "   ", "options": ["a", "b"]})
        with self.assertRaises(ValueError):
            svc.validate({"state": "x" * 6001, "question": "q?", "options": ["a", "b"]})

    def test_mock_http_end_to_end_and_cache(self):
        svc = DecisionService(MockBackend())
        srv = create_server("127.0.0.1", 0, svc)
        t = threading.Thread(target=srv.serve_forever, daemon=True)
        t.start()
        try:
            port = srv.server_address[1]
            code, health = _request(f"http://127.0.0.1:{port}/health")
            self.assertEqual(code, 200)
            self.assertTrue(health["ok"])
            self.assertEqual(health["backend"], "mock")

            bad_code, bad_body = _request(
                f"http://127.0.0.1:{port}/v1/decide",
                method="POST",
                body={"state": "s", "question": "q?", "options": ["a"]},
            )
            self.assertEqual(bad_code, 400)
            self.assertIn("error", bad_body)

            payload = {"state": "Iris is at the market.", "question": "What next?", "options": ["Wait", "Greet"]}
            c1, r1 = _request(f"http://127.0.0.1:{port}/v1/decide", method="POST", body=payload)
            self.assertEqual(c1, 200)
            self.assertFalse(r1["cached"])
            self.assertAlmostEqual(sum(r1["probabilities"]), 1.0, places=5)

            c2, r2 = _request(f"http://127.0.0.1:{port}/v1/decide", method="POST", body=payload)
            self.assertEqual(c2, 200)
            self.assertTrue(r2["cached"])
            self.assertEqual(r1["probabilities"], r2["probabilities"])
            self.assertEqual(r1["best"], r2["best"])
        finally:
            srv.shutdown()
            srv.server_close()

    def test_llamacpp_backend_parsing_with_stub(self):
        stub_payload = {
            "choices": [
                {
                    "logprobs": {
                        "content": [
                            {
                                "top_logprobs": [
                                    {"token": " B", "logprob": -0.1},
                                    {"token": " A", "logprob": -2.4},
                                ]
                            }
                        ]
                    }
                }
            ]
        }

        class StubHandler(BaseHTTPRequestHandler):
            def do_POST(self):  # noqa: N802
                length = int(self.headers.get("Content-Length", "0"))
                self.rfile.read(length)
                raw = json.dumps(stub_payload).encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)

            def log_message(self, fmt, *args):  # noqa: A003
                return

        stub = HTTPServer(("127.0.0.1", 0), StubHandler)
        t = threading.Thread(target=stub.serve_forever, daemon=True)
        t.start()
        try:
            backend = LlamaCppBackend(f"http://127.0.0.1:{stub.server_address[1]}")
            probs = backend.score("Test state", "Pick one?", ["First", "Second", "Third"])
            self.assertEqual(len(probs), 3)
            self.assertAlmostEqual(sum(probs), 1.0, places=6)
            self.assertGreater(probs[1], probs[0])
            self.assertGreater(probs[2], 0.0)
            self.assertLess(probs[2], probs[0])

            with mock.patch.dict(os.environ, {"HTTP_PROXY": "http://127.0.0.1:9", "http_proxy": "http://127.0.0.1:9"}):
                proxied_probs = backend.score("Test state", "Pick one?", ["First", "Second", "Third"])
                self.assertGreater(proxied_probs[1], proxied_probs[0])
        finally:
            stub.shutdown()
            stub.server_close()


if __name__ == "__main__":
    unittest.main()
