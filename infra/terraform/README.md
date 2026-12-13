# Terraform (`infra/terraform/`)

Описывает внешнюю инфраструктуру проекта:
- **Cloudflare** ([dns.tf](dns.tf)) — `A`-записи для сайта и серверной Grafana.
- **Grafana Cloud** ([grafana.tf](grafana.tf)) — интеграция Alertmanager (IRM), опциональный маршрут в Telegram и 4 внешние Uptime-проверки (Synthetic Monitoring).
- **Infisical** ([infisical.tf](infisical.tf)) — автоматическая синхронизация выходных значений Terraform (`GRAFANA_IRM_WEBHOOK_URL` и `DMS_WEBHOOK_URL` в `/grafana`), чтобы Ansible забирал их сам.
- **State** ([versions.tf](versions.tf)) — хранится в Cloudflare R2 с нативной блокировкой (`use_lockfile = true`).

## GitOps (основной способ)

Запускается автоматически через [.github/workflows/terraform.yaml](../../.github/workflows/terraform.yaml):
- **Pull Request** с изменениями Terraform или workflow запускает `fmt`, `init -backend=false` и `validate` без доступа к Infisical и R2.
- **Push в main** с такими изменениями после проверок запускает `plan` с секретами окружения `production`. Результат виден в Summary.
- **Вручную из main (Actions → Terraform → Run workflow)** — можно прогнать только `plan` (`apply = false`) или применить изменения (`apply = true`).

Все секреты и параметры бэкенда загружаются из **Infisical** (окружение `prod`):
- `/beget` — параметры VPS (`TF_VAR_server_ip`, а также `SSH_PRIVATE_KEY` и `ANSIBLE_USER` для Ansible).
- `/cloudflare` — доступ к R2 state backend (`R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, а также `AWS_ENDPOINT_URL_S3` и `TF_STATE_BUCKET` здесь или в GitHub Variables) и Cloudflare DNS (`TF_VAR_cloudflare_api_token`, `TF_VAR_cloudflare_zone_id`, `TF_VAR_site_domain`, `TF_VAR_grafana_domain`).
- `/grafana` — токены и параметры Grafana Cloud (`TF_VAR_grafana_url`, `TF_VAR_grafana_auth_token`, `TF_VAR_grafana_sm_access_token`, опционально `TF_VAR_grafana_sm_url`, `TF_VAR_grafana_telegram_channel_id`); сюда же Terraform автоматически записывает `GRAFANA_IRM_WEBHOOK_URL` и `DMS_WEBHOOK_URL`.

> Для автосинхронизации у Machine Identity в Infisical должны быть права на чтение и запись секретов (Create/Edit в `/grafana`).

## Локальный запуск (при необходимости отладки)

```bash
cd infra/terraform
export AWS_ACCESS_KEY_ID="..."
export AWS_SECRET_ACCESS_KEY="..."
export AWS_ENDPOINT_URL_S3="https://<ACCOUNT_ID>.r2.cloudflarestorage.com"

terraform init -backend-config="bucket=<имя-R2-бакета>"
terraform plan
```
