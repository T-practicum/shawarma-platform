import threading
import unittest
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, HTTPServer
from unittest.mock import patch

import traffic


class Api(BaseHTTPRequestHandler):
    def do_GET(self):
        status, body = {
            traffic.PLACES: (200, b'[{"id":7}]'),
            traffic.PRIVATE: (401, b''),
            traffic.MISSING: (404, b''),
            '/api/v1/alerts': (200, b'{"data":{"alerts":[{"labels":{"alertname":"HighApiRequestRate"},"state":"firing"}]}}'),
        }[self.path]
        self.send_response(status)
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_):
        pass


class TrafficTest(unittest.TestCase):
    def test_seasonality(self):
        rates = [traffic.background_rate(i) for i in range(600)]
        self.assertAlmostEqual(min(rates), 0.5)
        self.assertAlmostEqual(max(rates), 3.5)
        self.assertAlmostEqual(sum(rates)/600, 2)
        self.assertAlmostEqual(traffic.background_rate(70), traffic.background_rate(670))

    def test_routes(self):
        with patch.object(traffic.random, "random", side_effect=[0, .02, .04, .5, .9, .9]):
            self.assertEqual([traffic.choose_path([7]) for _ in range(5)], [
                traffic.PRIVATE, traffic.MISSING, traffic.PLACES,
                traffic.PLACES + "/7", "/api/v1/places/7/menu"])
            self.assertEqual(traffic.choose_path([]), traffic.PLACES)

    def test_http(self):
        with HTTPServer(("127.0.0.1", 0), Api) as server:
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                with patch.object(traffic, "HTTPConnection",
                                  lambda *_args, **_kw: HTTPConnection(*server.server_address, timeout=2)):
                    self.assertEqual(traffic.request(traffic.PLACES), (200, [7]))
                    self.assertEqual(traffic.request(traffic.PRIVATE)[0], 401)
                    self.assertEqual(traffic.request(traffic.MISSING)[0], 404)
                    self.assertEqual(traffic.alert_state(), "firing")
            finally:
                server.shutdown()
                thread.join()

    def test_spike_stops(self):
        with patch.object(traffic, "SPIKE_SECONDS", .25), patch.object(
            traffic, "request", return_value=(200, [])
        ) as request:
            self.assertEqual(traffic.run(True, threading.Event()), 1)
            self.assertTrue(0 < request.call_count <= 8)
            request.assert_called_with(traffic.PLACES)
