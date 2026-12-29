#!/usr/bin/env python3
"""Render a standalone HTTPS site, preserving the shared SkillHub proxy rules."""
import argparse
from pathlib import Path
import re
import sys


def render(host, letsencrypt=False):
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9.-]*", host):
        raise ValueError("Expected a hostname or IPv4 address with no port or scheme")
    root = Path(__file__).resolve().parents[2]
    site = (root / "web/nginx.conf.template").read_text(encoding="utf-8")
    cert = "/etc/ssl/certs/skillhub.crt"
    key = "/etc/ssl/private/skillhub.key"
    if letsencrypt:
        cert = f"/etc/letsencrypt/live/{host}/fullchain.pem"
        key = f"/etc/letsencrypt/live/{host}/privkey.pem"
    rules = {
        "    listen 80;": f"""    listen 443 ssl;
    listen 8082 ssl;
    client_body_temp_path /data/skillhub/nginx/body;
    proxy_temp_path /data/skillhub/nginx/proxy;
    ssl_certificate {cert};
    ssl_certificate_key {key};
    ssl_protocols TLSv1.2 TLSv1.3;
    error_page 497 =308 https://{host}:$server_port$request_uri;
    proxy_read_timeout 900s;
    proxy_send_timeout 900s;
    client_body_timeout 900s;
    proxy_request_buffering off;
    add_header X-Content-Type-Options nosniff always;
    add_header Referrer-Policy no-referrer always;""",
        "    resolver ${NGINX_LOCAL_RESOLVERS} valid=10s;": "",
        "${SKILLHUB_API_UPSTREAM}": "http://127.0.0.1:8080",
        "${SKILLHUB_TRUST_FORWARDED_PROTO}": "false",
        "/usr/share/nginx/html": "/data/skillhub/web/current",
        "client_max_body_size 100M;": "client_max_body_size 0;",
    }
    for source, target in rules.items():
        if site.count(source) != 1:
            raise ValueError(f"Check the updated web template before rendering {source!r}")
        site = site.replace(source, target)
    if "${" in site:
        raise ValueError("Unresolved environment variable in web template")
    return site + f"""
server {{
    listen 80 default_server;
    server_name _;
    location ^~ /.well-known/acme-challenge/ {{
        root /var/www/skillhub-acme;
        default_type text/plain;
        try_files $uri =404;
    }}
    location / {{ return 308 https://{host}:8082$request_uri; }}
}}
"""


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("host", help="Canonical hostname for HTTP redirects")
    parser.add_argument("--letsencrypt", action="store_true",
                        help="Use the Certbot lineage named after the canonical host")
    args = parser.parse_args()
    sys.stdout.write(render(args.host, args.letsencrypt))
