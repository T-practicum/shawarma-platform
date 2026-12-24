# Доставка уведомлений (Grafana)

- **Локальная `grafana:3000`** (`https://<GRAFANA_DOMAIN>/`, например `https://shawarma-grafana.liexer.tech/`) — только UI (4 дашборда: Prometheus + логи Loki); алерты не отправляет, на неё ведут ссылки из Telegram и внешняя проба `uptime["grafana"]`.
- **Grafana Cloud** ([`infra/terraform/grafana.tf`](../../infra/terraform/grafana.tf)) — приём, Jinja2-шаблоны Telegram (со ссылками на Grafana и [runbook алертов](runbooks/alerts.md) через `var.github_repository`), маршрутизация и эскалация.
- **Передача URL:** Terraform сохраняет `.alertmanager.link` и `.alertmanager.link/heartbeat/` в `infisical_secret.grafana_irm_webhook_url` и `infisical_secret.dms_webhook_url` ([`infisical.tf`](../../infra/terraform/infisical.tf)) → `production.env` → `alertmanager`. Тумблер **Heartbeat (15m)** включается один раз вручную в Grafana Cloud UI после первого `terraform apply`.

```mermaid
flowchart LR
    subgraph vps["VPS · локально"]
        prom["prometheus:9090<br/>rules/*.yml"] --> am["alertmanager:9093<br/>entrypoint.sh"]
        prom --> lgf["grafana:3000 (UI)<br/>Prometheus + Loki"]
    end

    subgraph cloud["Grafana Cloud · infra/terraform/grafana.tf"]
        irm_am["grafana_oncall_integration.alertmanager<br/>URL: GRAFANA_IRM_WEBHOOK_URL"]
        dms["Heartbeat · 15m<br/>URL: DMS_WEBHOOK_URL"]
        r_warn["grafana_oncall_route.telegram_warning<br/>pos 0 · jinja2: severity=='warning'"]
        r_crit["grafana_oncall_route.telegram<br/>pos 1 · regex: '.*'"]

        sm["grafana_synthetic_monitoring_check.uptime<br/>4 URL · 3m · Frankfurt/London"]
        ga["check_alerts.uptime → notification_policy.default<br/>→ grafana_contact_point.synthetics"]
        irm_syn["grafana_oncall_integration.synthetics<br/>URL: .synthetics.link"]
        r_syn["grafana_oncall_route.synthetics_telegram<br/>pos 0 · '.*'"]

        esc["grafana_oncall_escalation_chain.default<br/>[TF1] Shawarma Default"]

        irm_am --> r_warn --> esc
        irm_am --> r_crit --> esc
        dms -->|"нет Watchdog 15m"| r_crit
        sm --> ga -->|".synthetics.link"| irm_syn --> r_syn --> esc
    end

    subgraph tg["Telegram"]
        tg_w["Warning-канал<br/>grafana_telegram_warning_channel_id"]
        tg_c["Critical-канал<br/>grafana_telegram_channel_id"]
    end

    am -->|"grafana_irm"| irm_am
    am -->|"Watchdog · 5m"| dms
    sm -.->|"HTTPS GET · 3m"| vps

    esc -->|"warning"| tg_w
    esc -->|"critical / DMS / Synthetics"| tg_c
    tg_c -.->|"ссылка 📊 Grafana"| lgf
```

| Поток | URL / Вебхук | Ресурсы Terraform | Куда приходит |
|---|---|---|---|
| **Локальные алерты** | `GRAFANA_IRM_WEBHOOK_URL` (`alertmanager.link`) | `grafana_oncall_integration.alertmanager` → `route.telegram_warning` / `route.telegram` → `escalation_chain.default` | `warning` → Warning-чат (если задан `grafana_telegram_warning_channel_id`, иначе в Critical-чат); `critical` → Critical-чат |
| **Dead Man's Switch** | `DMS_WEBHOOK_URL` (`alertmanager.link/heartbeat/`) | `Watchdog` (5m) → Heartbeat (15m) → `route.telegram` → `escalation_chain.default` | Critical-чат (если упал VPS/Prometheus) |
| **Внешний Uptime** | `synthetics.link` (внутри Cloud) | `synthetic_monitoring_check.uptime` → `check_alerts.uptime` → `notification_policy.default` → `contact_point.synthetics` → `integration.synthetics` → `route.synthetics_telegram` → `escalation_chain.default` | Critical-чат (`client`, `admin`, `readiness`, `grafana`) |
