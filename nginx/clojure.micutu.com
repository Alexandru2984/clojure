server {
    listen 80;
    listen [::]:80;
    server_name clojure.micutu.com;
    location ^~ /.well-known/acme-challenge/ {
        root /var/www/letsencrypt;
        default_type "text/plain";
        try_files $uri =404;
    }

    location / {
        return 301 https://$host$request_uri;
    }
}

server {
    listen 443 ssl;
    listen [::]:443 ssl;
    http2 on;
    server_name clojure.micutu.com;
    include snippets/block-dotfiles.conf;

    access_log /var/log/nginx/clojure-canary.access.log combined_private;
    access_log /var/log/nginx/vhost-access.log vhost_extended;
    error_log /var/log/nginx/clojure-canary.error.log warn;
    server_tokens off;
    client_max_body_size 40k;

    # Only accept traffic that came through Cloudflare. $from_cloudflare_origin is set
    # in conf.d/cloudflare-origin-guard.conf from the real TCP peer.
    set $clojure_origin_allowed $from_cloudflare_origin;
    if ($clojure_origin_allowed = 0) {
        return 403;
    }

    ssl_certificate /etc/letsencrypt/live/clojure.micutu.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/clojure.micutu.com/privkey.pem;
    ssl_protocols TLSv1.2 TLSv1.3;
    ssl_session_cache shared:clojure_canary_tls:10m;
    ssl_session_timeout 1d;
    ssl_session_tickets off;

    add_header X-Frame-Options "DENY" always;
    add_header X-Content-Type-Options "nosniff" always;
    add_header Referrer-Policy "strict-origin-when-cross-origin" always;
    add_header Permissions-Policy "camera=(), microphone=(), geolocation=()" always;
    add_header Strict-Transport-Security "max-age=31536000; includeSubDomains" always;
    add_header Content-Security-Policy "default-src 'self'; script-src 'self' https://analytics.micutu.com https://static.cloudflareinsights.com; style-src 'self'; connect-src 'self' https://analytics.micutu.com https://cloudflareinsights.com; img-src 'self' data:; object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'" always;
    proxy_hide_header Content-Security-Policy;
    client_body_timeout 10s;
    client_header_timeout 10s;
    send_timeout 10s;

    location = /login {
        limit_req zone=clojure_eventpulse_login burst=3 nodelay;
        limit_req_status 429;
        proxy_pass http://127.0.0.1:8120;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header CF-Connecting-IP $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_connect_timeout 5s;
        proxy_read_timeout 30s;
        proxy_send_timeout 10s;
    }

    location /api/ {
        limit_req zone=clojure_eventpulse_api burst=20 nodelay;
        limit_req_status 429;
        proxy_pass http://127.0.0.1:8120;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header CF-Connecting-IP $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_connect_timeout 5s;
        proxy_read_timeout 30s;
        proxy_send_timeout 10s;
    }

    location = /api/events/stream {
        limit_conn clojure_eventpulse_sse_conn 3;
        limit_req zone=clojure_eventpulse_api burst=10 nodelay;
        limit_req_status 429;
        proxy_pass http://127.0.0.1:8120;
        proxy_http_version 1.1;
        proxy_set_header Connection "";
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header CF-Connecting-IP $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_buffering off;
        proxy_cache off;
        proxy_connect_timeout 5s;
        proxy_read_timeout 1h;
        proxy_send_timeout 1h;
    }

    location / {
        proxy_pass http://127.0.0.1:8120;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_set_header CF-Connecting-IP $remote_addr;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_connect_timeout 5s;
        proxy_read_timeout 60s;
        proxy_send_timeout 10s;
    }
}
