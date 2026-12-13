# Автоматическая запись выходных значений Terraform в Infisical,
# чтобы Ansible подтягивал их сам при следующем запуске без ручного копирования.

data "infisical_projects" "main" {
  slug = var.infisical_project_slug
}

resource "infisical_secret" "grafana_irm_webhook_url" {
  name         = "GRAFANA_IRM_WEBHOOK_URL"
  value        = grafana_oncall_integration.alertmanager.link
  env_slug     = var.infisical_env_slug
  workspace_id = data.infisical_projects.main.id
  folder_path  = "/grafana"
}

# URL Heartbeat (Dead Man's Switch) для Alertmanager Watchdog.
# Провайдер grafana/grafana не управляет тумблером Heartbeat, поэтому после первого apply
# нужно один раз включить Heartbeat (15 min) в Grafana Cloud UI -> интеграция -> Heartbeat Settings.
resource "infisical_secret" "dms_webhook_url" {
  name         = "DMS_WEBHOOK_URL"
  value        = "${trimsuffix(grafana_oncall_integration.alertmanager.link, "/")}/heartbeat/"
  env_slug     = var.infisical_env_slug
  workspace_id = data.infisical_projects.main.id
  folder_path  = "/grafana"
}
