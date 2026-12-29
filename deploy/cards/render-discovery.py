"""Render the SkillHub loopback relay and application environment into a private directory."""
import argparse
import os
from pathlib import Path
import re
import secrets
from urllib.parse import urlsplit

def render(url, key, token, rerank=False):
    gateway = urlsplit(url)
    if (gateway.scheme not in ('http', 'https') or gateway.path.rstrip('/') not in ('', '/v1')
            or not re.fullmatch(r'[a-zA-Z0-9.-]+(?::[0-9]+)?', gateway.netloc)
            or not gateway.hostname or gateway.query or gateway.fragment
            or gateway.port == 0 or not re.fullmatch(r'[a-zA-Z0-9_.~+=:/-]+', key)):
        raise ValueError('Invalid gateway origin or API key format')
    env = f"""SKILLHUB_DISCOVERY_ENABLED=true
SKILLHUB_DISCOVERY_MODE=vector
SKILLHUB_DISCOVERY_EMBEDDING_ENDPOINT=http://127.0.0.1:981/v1/embeddings
SKILLHUB_DISCOVERY_EMBEDDING_SECRET={token}
SKILLHUB_DISCOVERY_EMBEDDING_MODEL=qwen3-embedding-4b
SKILLHUB_DISCOVERY_EMBEDDING_REVISION=deployment-v1
SKILLHUB_DISCOVERY_EMBEDDING_DIMENSIONS=2560
SKILLHUB_DISCOVERY_EMBEDDING_QUERY_PREFIX=
SKILLHUB_DISCOVERY_EMBEDDING_PASSAGE_PREFIX=
SKILLHUB_DISCOVERY_EMBEDDING_THRESHOLD=0.0
SKILLHUB_DISCOVERY_SELECTOR_ENABLED=true
SKILLHUB_DISCOVERY_SELECTOR_DISABLE_THINKING=true
SKILLHUB_DISCOVERY_SELECTOR_ENDPOINT=http://127.0.0.1:981/v1/chat/completions
SKILLHUB_DISCOVERY_SELECTOR_MODEL=qwen4-35b-a3b
SKILLHUB_DISCOVERY_SELECTOR_SECRET={token}
SKILLHUB_DISCOVERY_FILTER_ENABLED=false
"""
    rerank_route = ""
    if rerank:
        env += f"""SKILLHUB_DISCOVERY_RERANKER_ENABLED=true
SKILLHUB_DISCOVERY_RERANKER_MODEL=qwen3-reranker-4b
SKILLHUB_DISCOVERY_RERANKER_ENDPOINT=http://127.0.0.1:981/v1/rerank
SKILLHUB_DISCOVERY_RERANKER_SECRET={token}
"""
        rerank_route = f"location = /v1/rerank {{ proxy_pass {gateway.scheme}://{gateway.netloc}/v1/rerank; }}\n    "
    relay = f"""log_format skillhub_model '$uri $status $request_time $body_bytes_sent';
server {{
    listen 127.0.0.1:981;
    server_name _;
    access_log /var/log/nginx/skillhub-model.log skillhub_model;
    client_max_body_size 1m;
    client_body_buffer_size 1m;
    if ($http_authorization != "Bearer {token}") {{ return 403; }}
    if ($request_method != POST) {{ return 405; }}
    if ($args != "") {{ return 400; }}
    proxy_http_version 1.1;
    proxy_pass_request_headers off;
    proxy_set_header Connection "";
    proxy_set_header Authorization "Bearer {key}";
    proxy_set_header Content-Type application/json;
    proxy_ssl_server_name on;
    proxy_ssl_verify on;
    proxy_ssl_trusted_certificate /etc/ssl/certs/ca-certificates.crt;
    proxy_connect_timeout 3s;
    proxy_read_timeout 29s;
    proxy_next_upstream off;
    proxy_buffering off;
    proxy_ignore_headers X-Accel-Redirect;
    location = /v1/embeddings {{ proxy_pass {gateway.scheme}://{gateway.netloc}/v1/embeddings; }}
    location = /v1/chat/completions {{ proxy_pass {gateway.scheme}://{gateway.netloc}/v1/chat/completions; }}
    {rerank_route}location / {{ return 404; }}
}}
"""
    return env, relay

if __name__ == '__main__':
    os.umask(0o077)
    parser = argparse.ArgumentParser()
    parser.add_argument("output", type=Path)
    parser.add_argument("--rerank", action="store_true", help="Rank the top 100 before selection")
    args = parser.parse_args()
    out = args.output
    out.mkdir(mode=0o700, exist_ok=True)
    if out.stat().st_mode & 0o077:
        raise SystemExit('Use a private output directory')
    env, relay = render(os.environ['LLM_API_URL'].strip(), os.environ['LLM_API_KEY'].strip(),
                        secrets.token_hex(32), rerank=args.rerank)
    for filename, content in [('discovery.env', env), ('relay.conf', relay)]:
        with (out / filename).open('x') as stream:
            stream.write(content)
