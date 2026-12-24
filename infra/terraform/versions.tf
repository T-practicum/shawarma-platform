terraform {
  required_version = ">= 1.10"

  # Состояние хранится в Cloudflare R2 (S3-совместимый бэкенд с нативной блокировкой).
  # Ключи и endpoint подтягиваются из Infisical (/cloudflare):
  #   R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY, AWS_ENDPOINT_URL_S3, TF_STATE_BUCKET.
  backend "s3" {
    key                         = "prod/terraform.tfstate"
    region                      = "auto"
    skip_credentials_validation = true
    skip_metadata_api_check     = true
    skip_region_validation      = true
    skip_requesting_account_id  = true
    skip_s3_checksum            = true
    use_path_style              = true
    use_lockfile                = true
  }

  required_providers {
    cloudflare = {
      source  = "cloudflare/cloudflare"
      version = "~> 5.30"
    }
    grafana = {
      source  = "grafana/grafana"
      version = "~> 3.25"
    }
    infisical = {
      source  = "infisical/infisical"
      version = "~> 0.20"
    }
  }
}

provider "cloudflare" {
  api_token = var.cloudflare_api_token
}

provider "grafana" {
  url             = var.grafana_url
  auth            = var.grafana_auth_token
  sm_url          = var.grafana_sm_url
  sm_access_token = var.grafana_sm_access_token
}

provider "infisical" {
  host = var.infisical_host

  auth = {
    universal = {
      client_id     = var.infisical_client_id
      client_secret = var.infisical_client_secret
    }
  }
}
