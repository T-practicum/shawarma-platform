# Все значения в GitOps приходят из Infisical (/beget, /cloudflare, /grafana) как переменные TF_VAR_<имя>.
# Для локального запуска можно скопировать terraform.tfvars.example -> terraform.tfvars.

# --- Сервер (Infisical /beget) ---
variable "server_ip" {
  description = "Публичный IPv4 продакшн-VPS"
  type        = string
}

# --- Cloudflare (DNS, Infisical /cloudflare) ---
variable "cloudflare_api_token" {
  description = "API Token Cloudflare с правом Zone:DNS:Edit"
  type        = string
  sensitive   = true
}

variable "cloudflare_zone_id" {
  description = "Zone ID домена в Cloudflare (вкладка Overview)"
  type        = string
}

variable "site_domain" {
  description = "Основной домен сайта, админки и API"
  type        = string
}

variable "grafana_domain" {
  description = "Поддомен серверной Grafana"
  type        = string
}

# --- Grafana Cloud (IRM + Synthetic Monitoring, Infisical /grafana) ---
variable "grafana_url" {
  description = "URL стека Grafana Cloud (https://<stack>.grafana.net)"
  type        = string
}

variable "grafana_auth_token" {
  description = "Service Account Token (роль Admin — для Grafana и IRM)"
  type        = string
  sensitive   = true
}

variable "grafana_sm_access_token" {
  description = "Access Token для Synthetic Monitoring (Synthetics -> Config)"
  type        = string
  sensitive   = true
}

variable "grafana_sm_url" {
  description = "API URL Synthetic Monitoring"
  type        = string
  default     = "https://synthetic-monitoring-api-eu-west-2.grafana.net"
}

variable "grafana_resource_prefix" {
  description = "Префикс имён ресурсов в Grafana Cloud"
  type        = string
  default     = "[TF1]"
}

variable "synthetic_probes" {
  description = "Локации проверок Synthetic Monitoring"
  type        = list(string)
  default     = ["Frankfurt", "London"]
}

variable "grafana_telegram_channel_id" {
  description = "ID Telegram-канала в Grafana IRM для critical-алертов и Synthetics (если пусто — маршрут не создаётся)"
  type        = string
  default     = ""
}

variable "grafana_telegram_warning_channel_id" {
  description = "ID второго Telegram-канала в Grafana IRM для warning-алертов (если пусто — warning идут в основной канал)"
  type        = string
  default     = ""
}

# --- Репозиторий GitHub (автоматически передаётся из github.repository в CI) ---
variable "github_repository" {
  description = "Репозиторий GitHub в формате owner/repo для ссылок на runbook в алертах"
  type        = string
  default     = "T-practicum/shawarma-platform"
}

# --- Infisical (автосинхронизация outputs обратно в Infisical для Ansible) ---
variable "infisical_host" {
  description = "URL инстанса Infisical"
  type        = string
  default     = "https://app.infisical.com"
}

variable "infisical_client_id" {
  description = "Machine Identity Client ID (Universal Auth)"
  type        = string
  sensitive   = true
}

variable "infisical_client_secret" {
  description = "Machine Identity Client Secret (Universal Auth)"
  type        = string
  sensitive   = true
}

variable "infisical_project_slug" {
  description = "Slug проекта в Infisical"
  type        = string
}

variable "infisical_env_slug" {
  description = "Окружение в Infisical"
  type        = string
  default     = "prod"
}
