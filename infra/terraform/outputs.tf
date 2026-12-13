output "server_ip" {
  description = "Публичный IPv4-адрес VPS"
  value       = var.server_ip
}

output "site_url" {
  description = "Публичный адрес сайта"
  value       = "https://${cloudflare_dns_record.site.name}/"
}

output "grafana_url" {
  description = "Публичный адрес серверной Grafana"
  value       = "https://${cloudflare_dns_record.grafana.name}/"
}

output "grafana_irm_webhook_url" {
  description = "URL интеграции Alertmanager (автоматически синхронизируется в Infisical /grafana как GRAFANA_IRM_WEBHOOK_URL)"
  value       = grafana_oncall_integration.alertmanager.link
  sensitive   = true
}

output "dms_webhook_url" {
  description = "URL Heartbeat / Dead Man's Switch (автоматически синхронизируется в Infisical /grafana как DMS_WEBHOOK_URL; включить тумблер Heartbeat в Grafana UI)"
  value       = "${trimsuffix(grafana_oncall_integration.alertmanager.link, "/")}/heartbeat/"
  sensitive   = true
}
