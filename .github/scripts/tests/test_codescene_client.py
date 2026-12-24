"""Transport, URL normalization, and client tests."""

from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import threading
import unittest
import urllib.error

from codescene_test_support import TOKEN, FakeTransport, cs, make_client, response


class TransportSecurityTests(unittest.TestCase):
    def test_redirect_destination_is_never_contacted(self) -> None:
        landing_calls = []

        class Handler(BaseHTTPRequestHandler):
            def do_GET(self):
                if self.path == "/start":
                    self.send_response(302)
                    self.send_header("Location", f"http://127.0.0.1:{self.server.server_port}/landing")
                    self.end_headers()
                    return
                landing_calls.append(self.path)
                self.send_response(200)
                self.end_headers()
                self.wfile.write(b"{}")

            def log_message(self, *args):
                pass

        server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            transport = cs.UrllibTransport()
            result = transport.send(
                cs.TransportRequest(
                    method="GET",
                    url=f"http://127.0.0.1:{server.server_port}/start",
                    headers={"Authorization": f"Bearer {TOKEN}"},
                    timeout=5,
                )
            )
            self.assertEqual(result.status, 302)
            self.assertEqual(landing_calls, [])
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=5)


class NormalizeApiUrlTests(unittest.TestCase):
    def test_cloud_root_gets_v2_prefix(self) -> None:
        self.assertEqual(
            cs.normalize_api_url("https://api.codescene.io/"),
            "https://api.codescene.io/v2",
        )

    def test_on_prem_root_gets_api_v2_prefix(self) -> None:
        self.assertEqual(
            cs.normalize_api_url("https://codescene.example.com"),
            "https://codescene.example.com/api/v2",
        )

    def test_explicit_versioned_url_is_preserved(self) -> None:
        self.assertEqual(
            cs.normalize_api_url("https://example.com/codescene/api/v2/"),
            "https://example.com/codescene/api/v2",
        )

    def test_insecure_or_ambiguous_urls_are_rejected(self) -> None:
        for value in (
            "http://codescene.example.com/api/v2",
            "https://user:pass@codescene.example.com/api/v2",
            "https://codescene.example.com/not-the-api",
            "https://codescene.example.com/api/v2?token=x",
            "",
        ):
            with self.subTest(value=value), self.assertRaises(cs.CodeSceneError):
                cs.normalize_api_url(value)


class ClientTests(unittest.TestCase):
    def test_error_message_redacts_token(self) -> None:
        client, _ = make_client(lambda _: response(401, {"error": TOKEN}))
        with self.assertRaises(cs.ApiError) as caught:
            client.request("GET", "/projects/7")
        self.assertNotIn(TOKEN, str(caught.exception))
        self.assertIn("***", str(caught.exception))
        self.assertEqual(caught.exception.status, 401)

    def test_successful_response_is_also_redacted_before_artifact_export(self) -> None:
        client, _ = make_client(lambda _: response(200, {"echo": TOKEN}))
        result = client.request("GET", "/projects/7")
        self.assertEqual(result.data, {"echo": "***"})
        self.assertNotIn(TOKEN.encode(), result.raw_body)

    def test_retryable_response_is_retried(self) -> None:
        calls = 0

        def handler(_):
            nonlocal calls
            calls += 1
            return response(503, {"error": "busy"}) if calls == 1 else response(200, {"id": 7})

        sleeps: list[float] = []
        transport = FakeTransport(handler)
        client = cs.CodeSceneClient(
            "https://codescene.example.com/api/v2",
            TOKEN,
            7,
            transport=transport,
            sleep=sleeps.append,
            max_attempts=2,
        )
        result = client.request("GET", "/projects/7")
        self.assertEqual(result.data, {"id": 7})
        self.assertEqual(calls, 2)
        self.assertEqual(sleeps, [1.0])

    def test_analysis_trigger_post_is_not_retried(self) -> None:
        calls = 0

        def handler(_):
            nonlocal calls
            calls += 1
            return response(503, {"error": "busy"})

        sleeps: list[float] = []
        transport = FakeTransport(handler)
        client = cs.CodeSceneClient(
            "https://codescene.example.com/api/v2",
            TOKEN,
            7,
            transport=transport,
            sleep=sleeps.append,
            max_attempts=3,
        )
        with self.assertRaises(cs.ApiError):
            client.request("POST", "/projects/7/run-analysis")
        self.assertEqual(calls, 1)
        self.assertEqual(sleeps, [])

    def test_analysis_trigger_transport_error_is_not_retried(self) -> None:
        calls = 0

        def handler(_):
            nonlocal calls
            calls += 1
            raise urllib.error.URLError("response lost")

        sleeps: list[float] = []
        transport = FakeTransport(handler)
        client = cs.CodeSceneClient(
            "https://codescene.example.com/api/v2",
            TOKEN,
            7,
            transport=transport,
            sleep=sleeps.append,
            max_attempts=3,
        )
        with self.assertRaisesRegex(cs.CodeSceneError, "response lost"):
            client.request("POST", "/projects/7/run-analysis")
        self.assertEqual(calls, 1)
        self.assertEqual(sleeps, [])
