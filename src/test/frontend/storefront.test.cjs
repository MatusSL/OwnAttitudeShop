const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const vm = require('node:vm');
const {randomUUID} = require('node:crypto');

// A small DOM substitute tests API/state behavior without browser dependencies.
class Element {
    constructor(tag = 'div') {
        this.tag = tag;
        this.children = [];
        this.listeners = {};
        this.attributes = {};
        this.dataset = {};
        this.textContent = '';
        this.className = '';
        this.classList = {
            add: name => { this.className += ' ' + name; },
            remove: name => { this.className = this.className.split(' ').filter(item => item !== name).join(' '); },
            toggle: (name, active) => active ? this.classList.add(name) : this.classList.remove(name)
        };
    }
    append(...children) { this.children.push(...children); }
    replaceChildren(...children) { this.children = children; }
    addEventListener(event, listener) { this.listeners[event] = listener; }
    setAttribute(key, value) { this.attributes[key] = value; }
    showModal() { this.open = true; }
    close() { this.open = false; }
    remove() {}
}
function storage(seed = {}) {
    const data = new Map(Object.entries(seed));
    return {getItem: key => data.get(key) ?? null, setItem: (key, value) => data.set(key, value), removeItem: key => data.delete(key)};
}
async function storefront({products = [], storedBag = []} = {}) {
    const elements = new Map();
    const calls = [];
    const context = vm.createContext({
        document: {
            querySelector(selector) { if (!elements.has(selector)) elements.set(selector, new Element()); return elements.get(selector); },
            querySelectorAll: () => [], createElement: tag => new Element(tag)
        },
        sessionStorage: storage(), localStorage: storage({'oa-bag': JSON.stringify(storedBag)}),
        Intl, URL, Blob, FormData, crypto: {randomUUID}, setTimeout: () => 1, clearTimeout() {},
        location: {pathname: '/', assign(url) { this.destination = url; }},
        fetch: async (url, options) => {
            calls.push({url, ...options});
            const data = url.includes('/checkout') ? 'https://checkout.stripe.com/test' : {content: products, totalElements: products.length, totalPages: 1};
            return {ok: true, status: 200, json: async () => ({data})};
        }
    });
    vm.runInContext(readFileSync('src/main/resources/static/app.js', 'utf8'), context);
    await new Promise(resolve => setImmediate(resolve));
    return {context, elements, calls, run: code => vm.runInContext(code, context)};
}
const product = {id: '7f625776-a300-4568-bccb-25d29ae3a1da', name: 'Own tee', price: 29, stock: 2, category: 'TSHIRT', size: 'MEDIUM'};

test('catalog uses the paginated API and maps separate front/back images', async () => {
    const {elements, calls} = await storefront({products: [{product, frontImageDto: {contentUrl: '/front.jpg'}, backImageDto: {contentUrl: '/back.jpg'}}]});
    assert.equal(calls[0].url, '/api/v1/products?page=0&size=12');
    const visual = elements.get('#productGrid').children[0].children[0];
    assert.match(visual.className, /has-back/);
    assert.equal(visual.children[1].src, '/front.jpg');
    assert.equal(visual.children[2].src, '/back.jpg');
    assert.equal(elements.get('#productCount').textContent, '1 piece');
});

test('missing back cover keeps a front-only card', async () => {
    const {elements} = await storefront({products: [{product, frontImageDto: {contentUrl: '/front.jpg'}}]});
    assert.doesNotMatch(elements.get('#productGrid').children[0].children[0].className, /has-back/);
});

test('guest bag adds locally, persists, and prevents exceeding stock', async () => {
    const app = await storefront();
    app.context.fixture = product;
    await app.run('addToBag(fixture, document.createElement("button"))');
    await app.run('addToBag(fixture, document.createElement("button"))');
    await app.run('addToBag(fixture, document.createElement("button"))');
    assert.equal(app.run('bag[0].quantity'), 2);
    assert.equal(JSON.parse(app.context.localStorage.getItem('oa-bag'))[0].quantity, 2);
    assert.match(app.elements.get('#toast').textContent, /available stock/);
    assert.equal(app.calls.filter(call => call.method === 'POST').length, 0);
});

test('guest checkout sends only IDs/quantities and reuses its idempotency key', async () => {
    const app = await storefront({storedBag: [{productId: product.id, name: product.name, price: 29, quantity: 2, stock: 2}]});
    await app.elements.get('#checkoutButton').listeners.click();
    await app.elements.get('#checkoutButton').listeners.click();
    const requests = app.calls.filter(call => call.url === '/api/v1/checkout/guest');
    assert.equal(requests.length, 2);
    assert.deepEqual(JSON.parse(requests[0].body), {items: [{productId: product.id, quantity: 2}]});
    assert.equal(requests[0].headers['Idempotency-Key'], requests[1].headers['Idempotency-Key']);
    assert.equal(app.context.location.destination, 'https://checkout.stripe.com/test');
});

test('a slow product detail response cannot overwrite the piece opened after it', async () => {
    const app = await storefront();
    const pending = {};
    app.context.fetch = url => new Promise(resolve => { pending[url] = resolve; });
    const respond = (id, name) => pending['/api/v1/products/' + id]({ok: true, status: 200, json: async () => ({data: {...product, id, name, images: []}})});
    app.run('showProduct("first")');
    app.run('showProduct("second")');
    respond('second', 'Second piece');
    await new Promise(resolve => setImmediate(resolve));
    respond('first', 'First piece');
    await new Promise(resolve => setImmediate(resolve));
    const title = app.elements.get('#productDetail').children[0].children[1].children[1];
    assert.equal(title.textContent, 'Second piece');
});
