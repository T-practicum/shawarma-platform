FROM hashicorp/terraform:1.17.3 AS terraform
FROM debian:bookworm-slim

RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates git \
    && rm -rf /var/lib/apt/lists/*
COPY --from=terraform /bin/terraform /usr/local/bin/terraform

WORKDIR /tmp/tf-cache
COPY versions.tf .terraform.lock.hcl ./
RUN export TF_PLUGIN_CACHE_DIR=/opt/providers && mkdir -p "$TF_PLUGIN_CACHE_DIR" \
    && terraform init -backend=false -input=false -lockfile=readonly \
    && rm -rf /tmp/tf-cache

WORKDIR /workspace/infra/terraform
