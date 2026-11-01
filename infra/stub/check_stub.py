"""Contract checks without Docker; run: python3 -B infra/stub/check_stub.py."""
import importlib.util
import io
import json
from pathlib import Path
from unittest.mock import MagicMock, patch

spec = importlib.util.spec_from_file_location("stub", Path(__file__).parent / "server.py")
stub = importlib.util.module_from_spec(spec)
spec.loader.exec_module(stub)


def check(path, expected, available=True, reply=b"N"):
    handler = object.__new__(stub.Handler)
    handler.path = path
    handler.wfile = io.BytesIO()
    handler.send_response = MagicMock()
    handler.send_header = MagicMock()
    handler.end_headers = MagicMock()
    connection = MagicMock()
    connection.return_value.__enter__.return_value.recv.return_value = reply
    with patch.object(stub.socket, "create_connection", connection):
        if not available:
            connection.side_effect = OSError("database unavailable")
        handler.do_GET()
    handler.send_response.assert_called_once_with(expected)
    body = json.loads(handler.wfile.getvalue())
    if 'status' in body:
        assert body['status'] == ('UP' if expected == 200 else 'DOWN')
    if path.endswith('/liveness'):
        connection.assert_not_called()
    print(path, expected, body)


check('/', 200)
check('/unknown', 404)
check('/actuator/health', 200)
check('/actuator/health/readiness', 200)
check('/actuator/health/readiness', 503, available=False)
check('/actuator/health', 503, available=False)
check('/actuator/health/liveness', 200, available=False)
check('/actuator/health/readiness', 200, reply=b'S')
check('/actuator/health/readiness', 503, reply=b'')
check('/actuator/health/readiness', 503, reply=b'X')
