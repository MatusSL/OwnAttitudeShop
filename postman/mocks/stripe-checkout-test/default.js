// Local-only subset of Stripe Checkout, based on postman/specs/stripe-checkout-test.yaml.
// Each process starts with no sessions. No requests are forwarded to Stripe.
const http = require('http');
const sessions = new Map();

http.createServer((req, res) => {
  const send = (status, value) => {
    res.writeHead(status, {'Content-Type': 'application/json', 'Request-Id': 'req_local_simulation'});
    res.end(JSON.stringify(value));
  };
  if (req.method !== 'POST' || new URL(req.url, 'http://localhost').pathname !== '/v1/checkout/sessions') {
    return send(501, {error: {type: 'invalid_request_error', message: 'Endpoint not modeled by this test fixture'}});
  }
  const form = new URLSearchParams(req.body || {});
  const ref = form.get('client_reference_id');
  const key = req.headers['idempotency-key'];
  const error = message => ({error: {type: 'invalid_request_error', message}});
  if (!ref || !key || !key.includes(ref) || form.get('mode') !== 'payment' ||
      !form.get('success_url') || !form.get('cancel_url') ||
      !form.get('line_items[0][price_data][product_data][name]') ||
      Number(form.get('line_items[0][quantity]')) <= 0 ||
      Number(form.get('line_items[0][price_data][unit_amount]')) <= 0) {
    return send(400, error('Missing or invalid checkout parameters'));
  }
  // Fixture selectors, not Stripe behavior: suffixes select documented error response shapes.
  if (ref.endsWith('000000000400')) return send(400, error('Invalid checkout request'));
  if (ref.endsWith('000000000503')) {
    return send(503, {error: {type: 'api_error', message: 'Stripe temporarily unavailable'}});
  }
  const serialized = form.toString();
  const existing = sessions.get(key);
  if (existing) {
    if (existing.body !== serialized) {
      return send(400, {error: {type: 'idempotency_error', message: 'Same key used with different parameters'}});
    }
    return send(200, existing.session);
  }
  const session = {
    id: 'cs_test_' + ref.replaceAll('-', ''),
    object: 'checkout.session',
    client_reference_id: ref,
    payment_status: 'unpaid',
    status: 'open',
    url: 'https://checkout.stripe.test/' + ref
  };
  sessions.set(key, {body: serialized, session});
  return send(200, session);
}).listen(process.env.PORT || 4500);
