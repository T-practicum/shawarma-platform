# --- Grafana IRM (Alertmanager -> эскалация -> Telegram: critical & warning) ---

locals {
  alertmanager_telegram_title = <<-EOT
    {%- set labels = payload.get("commonLabels", {}) -%}
    {%- set sev = labels.get("severity", "info") | upper -%}
    {%- set svc = labels.get("service", labels.get("job", "platform")) -%}
    {%- set icons = {"postgres": "🐘", "backend": "⚙️", "bots-gateway": "🤖", "orders": "🌯", "auth": "🔐", "host": "🖥️", "docker": "🐳", "monitoring": "📡"} -%}
    {%- set icon = icons.get(svc, "🔔") -%}
    {%- set state = "🔴" if payload.get("status", "firing") == "firing" else "✅" -%}
    {{ state }} {{ icon }} [{{ sev }}] {{ labels.get("alertname", "Alert") }}
  EOT

  alertmanager_telegram_message = <<-EOT
    {%- set labels = payload.get("commonLabels", {}) -%}
    {%- set ann = payload.get("commonAnnotations", {}) -%}
    {%- set svc = labels.get("service", labels.get("job", "platform")) -%}
    {%- set names = {"postgres": "🐘 Postgres", "backend": "⚙️ Backend", "bots-gateway": "🤖 Bots Gateway", "orders": "🌯 Orders", "auth": "🔐 Auth", "host": "🖥️ Host", "docker": "🐳 Docker", "monitoring": "📡 Monitoring"} -%}
    Сервис: {{ names.get(svc, "🔔 " ~ svc) }}
    {%- if ann.get("summary") %}
    Причина: {{ ann.summary }}
    {%- endif %}
    {%- if ann.get("description") %}
    Детали: {{ ann.description }}
    {%- endif %}
    {%- if payload.get("alerts") and payload.alerts | length > 1 %}
    Активных событий: {{ payload.alerts | length }}
    {%- endif %}
    {%- if ann.get("dashboard_uid") %}
    📊 Grafana: https://${var.grafana_domain}/d/{{ ann.dashboard_uid }}
    {%- elif ann.get("dashboard_url") %}
    📊 Grafana: {{ ann.dashboard_url }}
    {%- endif %}
    {%- if ann.get("runbook_anchor") %}
    📘 Runbook: https://github.com/${var.github_repository}/blob/main/docs/operations/runbooks/alerts.md#{{ ann.runbook_anchor }}
    {%- elif ann.get("runbook_url") %}
    📘 Runbook: {{ ann.runbook_url }}
    {%- endif %}
  EOT

  synthetics_telegram_title = <<-EOT
    {%- set labels = payload.get("commonLabels", {}) -%}
    {%- set state = "🔴" if payload.get("status", "firing") == "firing" else "✅" -%}
    {{ state }} 🌐 [CRITICAL] {{ labels.get("alertname", "Synthetic Uptime") }}
  EOT

  synthetics_telegram_message = <<-EOT
    {%- set labels = payload.get("commonLabels", {}) -%}
    {%- set ann = payload.get("commonAnnotations", {}) -%}
    {%- set alertname = labels.get("alertname", "") -%}
    {%- set runbook_anchor = "tlstargetcertificateclosetoexpiring" if "TLS" in alertname else "probefailedexecutionstoohigh" -%}
    Сервис: 🌐 {{ labels.get("job", "External Uptime") }}
    {%- if labels.get("instance") %}
    Адрес: {{ labels.instance }}
    {%- endif %}
    {%- if ann.get("summary") %}
    Причина: {{ ann.summary }}
    {%- endif %}
    {%- if ann.get("description") %}
    Детали: {{ ann.description }}
    {%- endif %}
    📊 Grafana: https://${var.grafana_domain}/d/shawarma-application
    📘 Runbook: https://github.com/${var.github_repository}/blob/main/docs/operations/runbooks/alerts.md#{{ runbook_anchor }}
  EOT
}

resource "grafana_oncall_escalation_chain" "default" {
  name = "${var.grafana_resource_prefix} Shawarma Default"
}

resource "grafana_oncall_integration" "alertmanager" {
  name = "${var.grafana_resource_prefix} Shawarma Production"
  type = "alertmanager"

  templates {
    telegram {
      title   = trimspace(local.alertmanager_telegram_title)
      message = trimspace(local.alertmanager_telegram_message)
    }
  }

  default_route {
    escalation_chain_id = grafana_oncall_escalation_chain.default.id
  }
}

# Маршрут 0: warning-алерты уходят в отдельный Telegram-канал (если задан TF_VAR_grafana_telegram_warning_channel_id).
# перехватывает только warning уведомления в payload
resource "grafana_oncall_route" "telegram_warning" {
  count = var.grafana_telegram_warning_channel_id != "" ? 1 : 0

  integration_id      = grafana_oncall_integration.alertmanager.id
  escalation_chain_id = grafana_oncall_escalation_chain.default.id
  routing_type        = "jinja2"
  routing_regex       = "{{ payload.get('commonLabels', {}).get('severity') == 'warning' }}"
  position            = 0

  telegram {
    enabled = true
    id      = var.grafana_telegram_warning_channel_id
  }
}

# Маршрут 1: critical (и остальные) алерты уходят в основной боевой Telegram-канал.
# перехватывает все уведомления, которые не были ранее перехвачены
resource "grafana_oncall_route" "telegram" {
  count = var.grafana_telegram_channel_id != "" ? 1 : 0

  integration_id      = grafana_oncall_integration.alertmanager.id
  escalation_chain_id = grafana_oncall_escalation_chain.default.id
  routing_type        = "regex"
  routing_regex       = ".*"
  position            = var.grafana_telegram_warning_channel_id != "" ? 1 : 0

  telegram {
    enabled = true
    id      = var.grafana_telegram_channel_id
  }
}

# --- Grafana IRM + Alerting для Synthetic Monitoring -------------------------

# Входная интеграция IRM (тип grafana_alerting — отдельный от alertmanager из-за формата JSON)
resource "grafana_oncall_integration" "synthetics" {
  name = "${var.grafana_resource_prefix} Shawarma Synthetics"
  type = "grafana_alerting"

  templates {
    telegram {
      title   = trimspace(local.synthetics_telegram_title)
      message = trimspace(local.synthetics_telegram_message)
    }
  }

  default_route {
    escalation_chain_id = grafana_oncall_escalation_chain.default.id
  }
}

# Привязываем к IRM точке отправку внешних сбоев в критичный Telegram-канал
resource "grafana_oncall_route" "synthetics_telegram" {
  count = var.grafana_telegram_channel_id != "" ? 1 : 0

  integration_id      = grafana_oncall_integration.synthetics.id
  escalation_chain_id = grafana_oncall_escalation_chain.default.id
  routing_regex       = ".*"
  position            = 0

  telegram {
    enabled = true
    id      = var.grafana_telegram_channel_id
  }
}

# Contact Point в Grafana Alerting: отправляет ВНУТРЕННИЕ алерты Synthetics на webhook-URL IRM-интеграции
resource "grafana_contact_point" "synthetics" {
  name = "${var.grafana_resource_prefix} Shawarma Synthetics"

  oncall {
    url                     = grafana_oncall_integration.synthetics.link
    disable_resolve_message = false
  }
}

# Настраиваем политику: уведомления Grafana Alerting группирует алерты и направляет в IRM
resource "grafana_notification_policy" "default" {
  contact_point   = grafana_contact_point.synthetics.name
  group_by        = ["grafana_folder", "alertname"]
  group_wait      = "30s"
  group_interval  = "5m"
  repeat_interval = "4h"
}

# --- Synthetic Monitoring (внешний Uptime для 4 эндпоинтов) ------------------

data "grafana_synthetic_monitoring_probes" "main" {}

locals {
  uptime_checks = {
    client = {
      job          = "${var.grafana_resource_prefix} Client Frontend"
      target       = "https://${var.site_domain}/"
      status_codes = [200]
      body_regex   = []
    }
    admin = {
      job          = "${var.grafana_resource_prefix} Admin Frontend"
      target       = "https://${var.site_domain}/admin/"
      status_codes = [200]
      body_regex   = []
    }
    readiness = {
      job          = "${var.grafana_resource_prefix} Backend Readiness"
      target       = "https://${var.site_domain}/actuator/health/readiness"
      status_codes = [200]
      body_regex   = ["\"UP\""]
    }
    grafana = {
      job          = "${var.grafana_resource_prefix} Grafana UI"
      target       = "https://${var.grafana_domain}/"
      status_codes = [200, 302]
      body_regex   = []
    }
  }
}

resource "grafana_synthetic_monitoring_check" "uptime" {
  for_each = local.uptime_checks

  job       = each.value.job
  target    = each.value.target
  enabled   = true
  frequency = 180000 # 3 мин
  timeout   = 5000   # 5 сек

  probes = [
    for name in var.synthetic_probes : data.grafana_synthetic_monitoring_probes.main.probes[name]
    if contains(keys(data.grafana_synthetic_monitoring_probes.main.probes), name)
  ]

  settings {
    http {
      method                          = "GET"
      ip_version                      = "V4"
      valid_status_codes              = each.value.status_codes
      fail_if_not_ssl                 = true
      fail_if_body_not_matches_regexp = each.value.body_regex
    }
  }

  depends_on = [
    cloudflare_dns_record.site,
    cloudflare_dns_record.grafana,
  ]
}

resource "grafana_synthetic_monitoring_check_alerts" "uptime" {
  for_each = grafana_synthetic_monitoring_check.uptime

  check_id = each.value.id

  alerts = [
    {
      name      = "ProbeFailedExecutionsTooHigh"
      threshold = 1
      period    = "15m"
    },
    {
      name      = "TLSTargetCertificateCloseToExpiring"
      threshold = 14
      period    = ""
    },
  ]
}
