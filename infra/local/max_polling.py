"""Long Polling для тестового MAX-бота. В образ gateway этот модуль не входит."""

import http.client
import json
import ssl
import time
from contextlib import closing
from urllib.parse import urlencode

WEBHOOK = "/integrations/v1/webhooks/max"
TYPES = "bot_started,bot_stopped,message_created"


class MaxPolling:
    def __init__(self, settings, port, ca_file=None):
        self.name = settings["MAX_BOT_NAME"]
        self.token = settings["MAX_BOT_TOKEN"]
        self.secret = settings["MAX_WEBHOOK_SECRET"]
        self.port = port
        self.context = ssl.create_default_context()
        if ca_file:
            self.context.load_verify_locations(cafile=str(ca_file))
        self.marker = None
        self.pending = None
        self.delay = 0

    def get(self, path):
        # Не следуем редиректам с Authorization. Токен передаётся только в MAX.
        with closing(http.client.HTTPSConnection("platform-api2.max.ru", context=self.context, timeout=12)) as conn:
            conn.request("GET", path, headers={"Authorization": self.token})
            response = conn.getresponse()
            if 400 <= response.status < 500 and response.status not in (408, 429):
                raise RuntimeError(f"MAX HTTP {response.status}. Проверьте токен, webhook и другие процессы polling.")
            if response.status != 200:
                raise OSError(f"MAX HTTP {response.status}")
            data = json.load(response)
            if not isinstance(data, dict):
                raise ValueError("Некорректный ответ MAX")
            return data

    def check(self):
        if self.get("/me").get("username") != self.name:
            raise RuntimeError("Имя тестового MAX-бота не совпадает с MAX_BOT_NAME.")
        if self.get("/subscriptions").get("subscriptions") != []:
            raise RuntimeError("Для MAX polling нужен бот без webhook. Подписки не изменены.")

    def forward(self, update):
        with closing(http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)) as conn:
            conn.request("POST", WEBHOOK, json.dumps(update, ensure_ascii=False).encode(), {
                "Content-Type": "application/json", "X-Max-Bot-Api-Secret": self.secret,
            })
            status = conn.getresponse().status
            if 400 <= status < 500 and status not in (408, 429):
                raise RuntimeError(f"Локальный gateway отклонил событие MAX (HTTP {status}).")
            if status != 200:
                raise OSError(f"Локальный gateway HTTP {status}")

    def poll(self):
        # До первого marker MAX может не вернуть ту же страницу повторно.
        # Храним её до подтверждения gateway. Повторы безопасны благодаря inbox.
        if self.pending is None:
            params = {"timeout": 3, "limit": 50, "types": TYPES}
            if self.marker is not None:
                params["marker"] = self.marker
            page = self.get("/updates?" + urlencode(params))
            marker, updates = page.get("marker"), page.get("updates")
            if not isinstance(updates, list) or not all(isinstance(item, dict) for item in updates):
                raise ValueError("Некорректная страница событий MAX")
            if not (type(marker) is int or (marker is None and not updates)):
                raise ValueError("Некорректный marker MAX")
            self.pending = page
        for update in self.pending["updates"]:
            self.forward(update)
        if self.pending.get("marker") is not None:
            self.marker = self.pending["marker"]
        self.pending = None

    def tick(self):
        try:
            self.poll()
        except (OSError, http.client.HTTPException, ValueError) as error:
            self.delay = min(30, max(1, self.delay * 2))
            # Не выводить тело события, заголовки или текст сетевого исключения.
            print(f"MAX polling: {type(error).__name__}, повтор через {self.delay} с.", flush=True)
            time.sleep(self.delay)
        else:
            self.delay = 0
            time.sleep(0.3)
