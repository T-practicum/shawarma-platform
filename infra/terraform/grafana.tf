# --- Grafana IRM (Alertmanager -> эскалация -> Telegram) ---------------------

resource "grafana_oncall_escalation_chain" "default" {
  name = "${var.grafana_resource_prefix} Shawarma Default"
}

resource "grafana_oncall_integration" "alertmanager" {
  name = "${var.grafana_resource_prefix} Shawarma Production"
  type = "alertmanager"

  default_route {
    escalation_chain_id = grafana_oncall_escalation_chain.default.id
  }
}

# Если есть tg channel ID из Grafana, то кол-во ресурсов будет 1, иначе 0 (ничего не создаём) в декларативном стиле.
# при count > 0 заменяет default_route в grafana_oncall_integration.alertmanager на route с Telegram и эскалацией.
resource "grafana_oncall_route" "telegram" {
  count = var.grafana_telegram_channel_id != "" ? 1 : 0

  integration_id      = grafana_oncall_integration.alertmanager.id
  escalation_chain_id = grafana_oncall_escalation_chain.default.id
  routing_regex       = ".*"
  position            = 0

  telegram {
    enabled = true
    id      = var.grafana_telegram_channel_id
  }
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
