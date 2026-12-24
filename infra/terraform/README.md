# Terraform (`infra/terraform/`)

Описывает внешнюю инфраструктуру проекта:
- **Cloudflare** ([dns.tf](dns.tf)) — `A`-записи для сайта и серверной Grafana.
- **Grafana Cloud** ([grafana.tf](grafana.tf)) — интеграция Alertmanager (IRM) с Jinja2-шаблонами Telegram (прямые ссылки на Grafana и Runbook с учётом `github_repository`), раздельные маршруты в Telegram (`warning` в отдельный канал, `critical` и остальные в основной), отдельная интеграция IRM + Contact Point + Notification Policy для Synthetic Monitoring и 4 внешние Uptime-проверки с алертами (`ProbeFailedExecutionsTooHigh`, `TLSTargetCertificateCloseToExpiring`). Подробная схема — в [docs/operations/grafana.md](../../docs/operations/grafana.md).
- **Infisical** ([infisical.tf](infisical.tf)) — автоматическая синхронизация выходных значений Terraform (`GRAFANA_IRM_WEBHOOK_URL` и `DMS_WEBHOOK_URL` в `/grafana`), чтобы Ansible забирал их сам.
- **State** ([versions.tf](versions.tf)) — хранится в Cloudflare R2 с нативной блокировкой (`use_lockfile = true`).

## GitOps (основной способ)

Запускается автоматически через [.github/workflows/terraform.yaml](../../.github/workflows/terraform.yaml) внутри кэшируемого контейнера `terraform-tools` ([.github/workflows/tools.yaml](../../.github/workflows/tools.yaml), предзагруженные провайдеры в `/opt/providers`):
- **Pull Request** с изменениями `infra/terraform/**`, `.github/workflows/tools.yaml` или `.github/workflows/terraform.yaml` запускает `fmt`, `init -plugin-dir=/opt/providers -backend=false -lockfile=readonly` и `validate` без доступа к Infisical и R2.
- **Push в main** с такими изменениями при необходимости публикует обновлённый образ `terraform-tools` в GHCR и запускает `plan` с секретами окружения `production` (загрузка через [.github/actions/load-secrets](../../.github/actions/load-secrets/action.yml), плюс автоматическая передача `TF_VAR_github_repository`). Результат виден в Summary.
- **Вручную из main (Actions → Terraform (GitOps) → Run workflow)** — можно прогнать только `plan` (`apply = false`) или применить изменения (`apply = true`).

Все секреты и параметры бэкенда загружаются из **Infisical** (окружение `prod`):
- `/beget` — параметры VPS (`TF_VAR_server_ip`, а также `SSH_PRIVATE_KEY` и `ANSIBLE_USER` для Ansible).
- `/cloudflare` — доступ к R2 state backend (`R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, а также `AWS_ENDPOINT_URL_S3` и `TF_STATE_BUCKET` здесь или в GitHub Variables) и Cloudflare DNS (`TF_VAR_cloudflare_api_token`, `TF_VAR_cloudflare_zone_id`, `TF_VAR_site_domain`, `TF_VAR_grafana_domain`).
- `/grafana` — токены и параметры Grafana Cloud (`TF_VAR_grafana_url`, `TF_VAR_grafana_auth_token`, `TF_VAR_grafana_sm_access_token`, опционально `TF_VAR_grafana_sm_url`, `TF_VAR_grafana_telegram_channel_id` для critical/Synthetics, `TF_VAR_grafana_telegram_warning_channel_id` для warning); сюда же Terraform автоматически записывает `GRAFANA_IRM_WEBHOOK_URL` и `DMS_WEBHOOK_URL`.

> Для автосинхронизации у Machine Identity в Infisical должны быть права на чтение и запись секретов (Create/Edit в `/grafana`). После первого `apply` нужно один раз вручную включить тумблер **Heartbeat (15 min)** в Grafana Cloud UI (интеграция `Shawarma Production` → Heartbeat Settings), так как провайдер `grafana/grafana` не управляет им.

## Локальный запуск (при необходимости отладки)

```bash
cd infra/terraform
export AWS_ACCESS_KEY_ID="..."
export AWS_SECRET_ACCESS_KEY="..."
export AWS_ENDPOINT_URL_S3="https://<ACCOUNT_ID>.r2.cloudflarestorage.com"

terraform init -backend-config="bucket=<имя-R2-бакета>"
terraform plan
```
