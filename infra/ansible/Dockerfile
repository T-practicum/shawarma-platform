FROM python:3.13-slim-bookworm

RUN apt-get update && apt-get install -y --no-install-recommends openssh-client git \
    && rm -rf /var/lib/apt/lists/* \
    && pip install --no-cache-dir ansible-core==2.22.1 \
    && ansible-galaxy collection install -p /usr/share/ansible/collections \
        community.general:14.1.0 ansible.posix:2.2.2

WORKDIR /workspace/infra/ansible
