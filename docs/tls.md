# TLS (nginx + certbot)

nginx terminates TLS on 443 and redirects port 80 to HTTPS. Port 80 also serves
Let's Encrypt's HTTP-01 challenge from `/.well-known/acme-challenge/`. The
`certbot` service renews certificates every 12 hours, and nginx reloads every 6
hours (`docker/nginx/reload-certs.sh`) so it picks up renewed certificates.

Certificates live in `certbot/conf` (gitignored) at
`certbot/conf/live/$DOMAIN/{fullchain,privkey}.pem`. `DOMAIN` comes from `.env`.

## Local (self-signed)

```bash
echo 'DOMAIN=localhost' >> .env
mkdir -p certbot/conf/live/localhost certbot/www
openssl req -x509 -nodes -newkey rsa:2048 -days 30 -subj "/CN=localhost" \
  -addext "subjectAltName=DNS:localhost" \
  -keyout certbot/conf/live/localhost/privkey.pem \
  -out certbot/conf/live/localhost/fullchain.pem
docker compose up -d --build
```

Open https://localhost and accept the browser warning.

## VPS: first Let's Encrypt certificate

Prerequisites: the domain's A/AAAA record points at the VPS, and ports 80 and
443 are open in the provider firewall.

nginx won't start without a certificate, and certbot won't issue one into a
directory it doesn't manage. So start nginx on a temporary self-signed cert,
then delete it and let certbot issue the real one:

```bash
echo 'DOMAIN=shop.example.com' >> .env   # your domain
. ./.env
mkdir -p "certbot/conf/live/$DOMAIN" certbot/www
openssl req -x509 -nodes -newkey rsa:2048 -days 1 -subj "/CN=$DOMAIN" \
  -keyout "certbot/conf/live/$DOMAIN/privkey.pem" \
  -out "certbot/conf/live/$DOMAIN/fullchain.pem"
docker compose up -d --build

rm -rf "certbot/conf/live/$DOMAIN"
docker compose run --rm --entrypoint certbot certbot certonly \
  --webroot -w /var/www/certbot -d "$DOMAIN" \
  --email you@example.com --agree-tos --no-eff-email
docker compose exec nginx nginx -s reload
```

Add `--staging` to the `certonly` command for a first dry run. Let's Encrypt
rate-limits failed production attempts.

## Checks

```bash
curl -sI http://$DOMAIN/ | grep -i location        # 301 to https://
curl -sI https://$DOMAIN/ | grep -i strict-transport # HSTS (sent by Spring Security)
docker compose run --rm --entrypoint certbot certbot renew --dry-run
```
