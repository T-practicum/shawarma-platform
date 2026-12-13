# DNS-записи в Cloudflare.
# proxied = false ("серое облако"), чтобы Caddy сам выпускал TLS-сертификаты Let's Encrypt по :80.

resource "cloudflare_dns_record" "site" {
  zone_id = var.cloudflare_zone_id
  name    = var.site_domain
  type    = "A"
  content = var.server_ip
  ttl     = 300
  proxied = false
  comment = "Shawarma Platform — сайт, админка и API (Terraform)"
}

resource "cloudflare_dns_record" "grafana" {
  zone_id = var.cloudflare_zone_id
  name    = var.grafana_domain
  type    = "A"
  content = var.server_ip
  ttl     = 300
  proxied = false
  comment = "Shawarma Platform — серверная Grafana (Terraform)"
}
