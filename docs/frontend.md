# Storefront

The frontend is plain HTML, CSS, and JavaScript in `src/main/resources/static`.
Spring Boot serves it at **http://localhost:8080/**. No Node installation or
frontend build step is needed.

## Run locally

1. Start PostgreSQL and MinIO: `docker compose up -d`.
   On the first run, Compose builds pinned MinIO server/client releases from
   their official Go modules because the old public Quay images are unavailable.
   This needs internet access and can take a few minutes. To rebuild explicitly,
   use `docker compose up -d --build`.
2. Configure the backend's existing JWT and Stripe credentials, plus storage
   settings, as required by `src/main/resources/application.properties`.
3. Run `./mvnw spring-boot:run` and open http://localhost:8080/.

The storefront reads real API data. An empty database shows an empty collection;
there are no sample products or simulated payments.

## Try the functionality

- Browse categories and pages. Hover a product image or focus it with the keyboard
  to fade from `FRONT_COVER` to `BACK_COVER`. Open a product to view its full image
  gallery on desktop or touch devices. Products without a back cover keep their
  front image.
- Add pieces to the guest bag, change quantities, and remove them. Guest items are
  saved in localStorage. Checkout sends product IDs and quantities to the guest
  checkout endpoint; the backend calculates prices and opens Stripe Checkout.
- Create an account or sign in to use the backend account cart and view orders.
  The JWT is stored in sessionStorage and removed on sign-out. Guest and account
  bags remain separate. Account cart quantities can be increased with Add to bag;
  Remove deletes the whole line, matching the available API.
- Use **Manage products** in the footer while signed in as an existing admin.
  Upload the front image first, back image second, then gallery images. A normal
  sign-up does not grant admin permissions. If an image upload fails, submit again
  to retry the remaining images without creating a second product.
- Stripe returns to `/checkout/success` or `/checkout/cancel`, which serve the
  storefront. The success message does not claim payment confirmation; the Stripe
  webhook remains the source of truth for order status.

## Nginx later

All API calls and assets use same-origin paths. You can put Nginx in front of the
Spring Boot service without changing the JavaScript. Proxy `/api/` to Spring Boot
and either proxy the other paths too or serve the static directory directly.
When serving static files separately, route `/checkout/success` and
`/checkout/cancel` to `index.html`. Set Stripe's configured success/cancel URLs to
your deployed origin. Product image content URLs must also reach `/api/`.
