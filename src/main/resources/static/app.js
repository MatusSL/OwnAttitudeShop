const $ = (selector) => document.querySelector(selector);
const API = '/api/v1';
const money = (value, currency = 'EUR') => new Intl.NumberFormat('en-IE', {style: 'currency', currency}).format(value);
const categories = {TSHIRT: 'T-shirt', HOODIE: 'Hoodie', SWEATPANTS: 'Sweatpants', CAP: 'Cap', HAT: 'Hat', ACCESSORY: 'Accessory'};
const sizes = {SMALL: 'S', MEDIUM: 'M', LARGE: 'L', XLARGE: 'XL', XXLARGE: 'XXL'};
let token = sessionStorage.getItem('oa-token');
let guestBag;
try { guestBag = JSON.parse(localStorage.getItem('oa-bag') || '[]'); } catch { guestBag = []; }
if (!Array.isArray(guestBag)) guestBag = [];
let bag = [], category = '', page = 0, catalogRequest = 0, signup = false, orderPage = 0, bagReady = !token;
let toastTimer, detailRequest = 0;
function node(tag, className, text) {
    const element = document.createElement(tag);
    if (className) element.className = className;
    if (text !== undefined) element.textContent = text;
    return element;
}
function message(selector, text = '', type = '') {
    const element = $(selector);
    element.textContent = text;
    element.className = `message ${type}`;
}
function toast(text) {
    $('#toast').textContent = text;
    $('#toast').hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { $('#toast').hidden = true; }, 4000);
}
async function api(path, options = {}) {
    const headers = {...(token ? {Authorization: `Bearer ${token}`} : {}), ...options.headers};
    if (options.body && !(options.body instanceof FormData)) headers['Content-Type'] = 'application/json';
    const response = await fetch(API + path, {...options, headers});
    const payload = response.status === 204 ? null : await response.json().catch(() => null);
    if (!response.ok) {
        if (response.status === 401 && token) {
            token = null;
            sessionStorage.removeItem('oa-token');
            bagReady = false;
            updateAccount();
        }
        throw new Error(payload?.message || (response.status === 403 ? 'This action requires the appropriate account permissions.' : `Request failed (${response.status}). Please try again.`));
    }
    return payload?.data;
}
function openDialog(id) { $(id).showModal(); }
document.querySelectorAll('[data-close]').forEach(button => button.addEventListener('click', () => button.closest('dialog').close()));
document.querySelectorAll('dialog').forEach(dialog => dialog.addEventListener('click', event => { if (event.target === dialog) { const rect = dialog.getBoundingClientRect(); if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) dialog.close(); } }));
function imageElement(image, name, className) {
    const img = node('img', className);
    img.alt = image.altText || name;
    img.src = image.contentUrl;
    img.loading = 'lazy';
    img.addEventListener('error', () => { img.remove(); });
    return img;
}
function productCard(item) {
    const product = item.product;
    const card = node('article', 'product-card');
    const visual = node('button', 'product-visual');
    visual.type = 'button';
    visual.setAttribute('aria-label', `View ${product.name}${item.backImageDto ? ', focus or hover to see back cover' : ''}`);
    const placeholder = node('span', 'placeholder', 'OWN\nATTITUDE');
    visual.append(placeholder);
    if (item.frontImageDto?.contentUrl) visual.append(imageElement(item.frontImageDto, product.name + ' — front', 'front'));
    if (item.backImageDto?.contentUrl) {
        const back = imageElement(item.backImageDto, product.name + ' — back', 'back');
        back.addEventListener('error', () => visual.classList.remove('has-back'));
        visual.append(back);
        visual.classList.add('has-back');
    }
    visual.append(node('span', 'image-label', product.stock > 0 ? (item.backImageDto ? 'FRONT / BACK ↔' : categories[product.category]) : 'SOLD OUT'));
    visual.addEventListener('click', () => showProduct(product.id));
    const top = node('div', 'product-topline');
    const name = node('button', 'product-name', product.name);
    name.addEventListener('click', () => showProduct(product.id));
    top.append(name, node('span', 'product-price', money(product.price)));
    const bottom = node('div', 'product-bottom');
    const add = node('button', 'text-button', product.stock > 0 ? 'Add to bag +' : 'Sold out');
    add.disabled = product.stock <= 0;
    add.addEventListener('click', () => addToBag(product, add));
    bottom.append(node('span', 'muted', `${categories[product.category]} / ${sizes[product.size] || product.size}`), add);
    card.append(visual, top, bottom);
    return card;
}
async function loadProducts() {
    const request = ++catalogRequest;
    $('#productGrid').setAttribute('aria-busy', 'true');
    $('#refreshButton').disabled = true;
    message('#catalogMessage', 'Loading the collection…');
    try {
        const data = await api(`/products${category ? '/category/' + category : ''}?page=${page}&size=12`);
        if (request !== catalogRequest) return;
        $('#productGrid').replaceChildren(...data.content.map(productCard));
        $('#productCount').textContent = `${data.totalElements} ${data.totalElements === 1 ? 'piece' : 'pieces'}`;
        if (!data.content.length) {
            const empty = node('div', 'empty-state');
            empty.append(node('h3', '', 'Room for your next drop.'), node('p', 'muted', category ? 'No pieces in this category yet. Try another category.' : 'The collection is empty. Admins can add the first piece through Manage products.'));
            $('#productGrid').append(empty);
        }
        $('#previousPage').hidden = page === 0;
        $('#nextPage').hidden = page + 1 >= data.totalPages;
        $('#pageLabel').textContent = data.totalPages > 1 ? `${page + 1} / ${data.totalPages}` : '';
        message('#catalogMessage');
    } catch (error) {
        if (request !== catalogRequest) return;
        $('#productGrid').replaceChildren();
        $('#productCount').textContent = 'Unavailable';
        message('#catalogMessage', `Couldn't load the collection. ${error.message} Use Refresh to retry.`, 'error');
    } finally {
        if (request === catalogRequest) { $('#productGrid').setAttribute('aria-busy', 'false'); $('#refreshButton').disabled = false; }
    }
}
async function showProduct(id) {
    const request = ++detailRequest;
    $('#productDetail').textContent = 'Loading piece…';
    openDialog('#productDialog');
    try {
        const product = await api('/products/' + id);
        if (request !== detailRequest) return;
        const layout = node('div', 'detail-layout');
        const gallery = node('div');
        const images = [...(product.images || [])].sort((a, b) => ({FRONT_COVER: 0, BACK_COVER: 1, GALLERY: 2}[a.type] - {FRONT_COVER: 0, BACK_COVER: 1, GALLERY: 2}[b.type]) || a.sortOrder - b.sortOrder);
        if (images.length) {
            const main = imageElement(images[0], product.name, 'detail-image');
            gallery.append(main);
            const thumbs = node('div', 'detail-thumbs');
            images.forEach((image, index) => {
                const button = node('button');
                button.setAttribute('aria-label', `Show ${image.type.toLowerCase().replaceAll('_', ' ')} ${index + 1}`);
                button.append(imageElement(image, product.name, ''));
                button.addEventListener('click', () => { main.src = image.contentUrl; main.alt = image.altText || product.name; });
                thumbs.append(button);
            });
            gallery.append(thumbs);
        } else gallery.append(node('div', 'empty-state', 'Images coming soon.'));
        const copy = node('div', 'detail-copy');
        const title = node('h2', '', product.name); title.id = 'detailTitle';
        copy.append(node('p', 'eyebrow', categories[product.category]), title, node('p', 'detail-price', money(product.price)), node('p', 'description', product.description), node('p', 'muted', `Size ${sizes[product.size] || product.size} · ${product.stock > 0 ? product.stock + ' available' : 'Sold out'}`));
        const add = node('button', 'primary-button', product.stock > 0 ? 'Add to bag +' : 'Sold out');
        add.disabled = product.stock <= 0;
        add.addEventListener('click', () => addToBag(product, add));
        copy.append(add); layout.append(gallery, copy); $('#productDetail').replaceChildren(layout);
    } catch (error) { if (request === detailRequest) $('#productDetail').textContent = error.message; }
}
function saveGuestBag() { localStorage.setItem('oa-bag', JSON.stringify(guestBag)); }
async function loadBag() {
    bagReady = false;
    if (!token) { bag = guestBag; bagReady = true; renderBag(); return; }
    const carts = await api('/cart');
    bag = (carts.find(cart => cart.status === 'ACTIVE')?.items || []).map(item => ({...item, name: item.productName}));
    bagReady = true;
    renderBag();
}
function renderBag() {
    $('#bagCount').textContent = bag.reduce((sum, item) => sum + item.quantity, 0);
    $('#bagNote').textContent = token ? 'Your account bag. Guest items stay separate on this device.' : 'Your guest bag is saved on this device.';
    $('#bagItems').replaceChildren();
    if (!bag.length) $('#bagItems').append(node('div', 'empty-state', 'Your bag is waiting for a little attitude.'));
    bag.forEach(item => {
        const row = node('div', 'bag-item');
        const info = node('div');
        info.append(node('h3', '', item.name), node('span', 'muted', `${money(item.price)} each`));
        const quantity = node('div', 'quantity');
        if (!token) {
            for (const [label, delta] of [['−', -1], ['+', 1]]) {
                const button = node('button', '', label);
                button.setAttribute('aria-label', `${delta < 0 ? 'Decrease' : 'Increase'} quantity of ${item.name}`);
                button.disabled = delta > 0 && item.quantity >= Math.min(item.stock, 999);
                button.addEventListener('click', () => { item.quantity += delta; guestBag = guestBag.filter(entry => entry.quantity > 0); bag = guestBag; saveGuestBag(); renderBag(); });
                quantity.append(button);
                if (delta < 0) quantity.append(node('span', '', item.quantity));
            }
        } else quantity.append(node('span', '', `Qty ${item.quantity}`));
        const remove = node('button', 'text-button', 'Remove');
        remove.addEventListener('click', async () => {
            remove.disabled = true;
            try {
                if (token) await api('/cart/items/' + item.productId, {method: 'DELETE'});
                else { guestBag = guestBag.filter(entry => entry.productId !== item.productId); saveGuestBag(); }
                await loadBag();
            } catch (error) { message('#bagMessage', error.message, 'error'); remove.disabled = false; }
        });
        info.append(quantity, remove); row.append(info, node('strong', '', money(item.price * item.quantity))); $('#bagItems').append(row);
    });
    $('#bagTotal').textContent = money(bag.reduce((sum, item) => sum + item.price * item.quantity, 0));
    $('#checkoutButton').disabled = !bagReady || !bag.length;
}
async function addToBag(product, button) {
    button.disabled = true;
    try {
        if (token) await api('/cart/items', {method: 'POST', body: JSON.stringify({productId: product.id, quantity: 1})});
        else {
            const existing = guestBag.find(item => item.productId === product.id);
            if ((existing?.quantity || 0) >= Math.min(product.stock, 999)) throw new Error('You have reached the available stock for this piece.');
            if (existing) existing.quantity += 1;
            else guestBag.push({productId: product.id, name: product.name, price: product.price, quantity: 1, stock: product.stock});
            saveGuestBag();
        }
        await loadBag(); toast(`${product.name} added to your bag.`);
    } catch (error) { toast(error.message); } finally { button.disabled = false; }
}
$('#bagButton').addEventListener('click', async () => {
    openDialog('#bagDialog'); message('#bagMessage', 'Loading bag…');
    try { await loadBag(); message('#bagMessage'); } catch (error) { $('#checkoutButton').disabled = true; message('#bagMessage', error.message, 'error'); }
});
$('#checkoutButton').addEventListener('click', async () => {
    $('#checkoutButton').disabled = true; message('#bagMessage', 'Preparing secure checkout…');
    try {
        const items = bag.map(item => ({productId: item.productId, quantity: item.quantity})).sort((a,b) => a.productId.localeCompare(b.productId));
        const fingerprint = JSON.stringify({token, items});
        let attempt;
        try { attempt = JSON.parse(sessionStorage.getItem('oa-checkout')); } catch { /* Start a new checkout attempt. */ }
        if (attempt?.fingerprint !== fingerprint) attempt = {fingerprint, key: crypto.randomUUID()};
        sessionStorage.setItem('oa-checkout', JSON.stringify(attempt));
        const url = await api('/checkout' + (token ? '' : '/guest'), {method: 'POST', headers: {'Idempotency-Key': attempt.key}, ...(token ? {} : {body: JSON.stringify({items})})});
        const destination = new URL(url);
        if (destination.protocol !== 'https:') throw new Error('Checkout returned an invalid destination.');
        location.assign(destination.href);
    } catch (error) { message('#bagMessage', error.message, 'error'); $('#checkoutButton').disabled = !bag.length; }
});
function updateAccount() {
    $('#authSection').hidden = Boolean(token); $('#signedInSection').hidden = !token;
    $('#accountButton').textContent = token ? 'My account' : 'Account';
}
function authMode(create) {
    signup = create; $('#nameField').hidden = !create; $('#nameField input').required = create;
    $('#authSubmit').textContent = create ? 'Create account ↗' : 'Sign in ↗';
    $('#loginTab').classList.toggle('active', !create); $('#signupTab').classList.toggle('active', create);
    $('#authForm [name=password]').autocomplete = create ? 'new-password' : 'current-password'; message('#authMessage');
}
$('#loginTab').addEventListener('click', () => authMode(false));
$('#signupTab').addEventListener('click', () => authMode(true));
$('#accountButton').addEventListener('click', () => { updateAccount(); openDialog('#accountDialog'); });
$('#authForm').addEventListener('submit', async event => {
    event.preventDefault(); $('#authSubmit').disabled = true;
    try {
        const values = Object.fromEntries(new FormData(event.target)); if (!signup) delete values.name;
        token = await api('/auth/' + (signup ? 'sign-up' : 'login'), {method: 'POST', body: JSON.stringify(values)});
        sessionStorage.setItem('oa-token', token); updateAccount(); event.target.reset();
        message('#authMessage', 'Signed in successfully.', 'success'); await loadBag();
    } catch (error) { message('#authMessage', error.message, 'error'); } finally { $('#authSubmit').disabled = false; }
});
$('#logoutButton').addEventListener('click', async () => { token = null; sessionStorage.removeItem('oa-token'); $('#ordersList').replaceChildren(); $('#moreOrders').hidden = true; updateAccount(); await loadBag(); message('#authMessage', 'Signed out.'); });
async function loadOrders(append = false) {
    $('#ordersButton').disabled = true; $('#moreOrders').disabled = true;
    try {
        const data = await api(`/orders?page=${orderPage}&size=20`);
        if (!append) $('#ordersList').replaceChildren();
        if (!data.content.length && !append) $('#ordersList').append(node('p', 'muted', 'No orders yet.'));
        data.content.forEach(order => {
            const entry = node('article', 'order');
            entry.append(node('h3', '', `Order ${order.id}`), node('p', '', order.status.replaceAll('_', ' ')));
            order.items.forEach(item => entry.append(node('div', '', `${item.quantity} × ${item.productName}`)));
            entry.append(node('strong', '', money(order.total, order.currency))); $('#ordersList').append(entry);
        });
        $('#moreOrders').hidden = orderPage + 1 >= data.totalPages;
        message('#authMessage');
    } catch (error) { message('#authMessage', error.message, 'error'); } finally { $('#ordersButton').disabled = false; $('#moreOrders').disabled = false; }
}
$('#ordersButton').addEventListener('click', () => { orderPage = 0; loadOrders(); });
$('#moreOrders').addEventListener('click', () => { orderPage += 1; loadOrders(true); });
$('#manageButton').addEventListener('click', () => openDialog('#manageDialog'));
$('#productImages').addEventListener('change', () => {
    $('#imageSelection').replaceChildren(...[...$('#productImages').files].map((file, index) => node('div', 'selected-image', `${file.name} — ${['FRONT COVER', 'BACK COVER'][index] || 'GALLERY'}`)));
});
let createdProduct = null;
$('#productForm').addEventListener('submit', async event => {
    event.preventDefault(); $('#submitButton').disabled = true;
    const values = Object.fromEntries(new FormData(event.target));
    const product = {name: values.name, category: values.category, size: values.size, description: values.description, price: Number(values.price), weight: Number(values.weight), stock: Number(values.stock)};
    try {
        if (!token) throw new Error('Sign in with an admin account first.');
        if (!createdProduct) { message('#formMessage', 'Creating product…'); createdProduct = {id: (await api('/products', {method: 'POST', body: JSON.stringify(product)})).id, uploaded: 0}; }
        const files = [...$('#productImages').files];
        for (let index = createdProduct.uploaded; index < files.length; index++) {
            message('#formMessage', `Uploading image ${index + 1} of ${files.length}…`);
            const body = new FormData();
            body.append('metadata', new Blob([JSON.stringify({type: ['FRONT_COVER', 'BACK_COVER'][index] || 'GALLERY', altText: files[index].name.replace(/\.[^.]+$/, ''), sortOrder: index})], {type: 'application/json'}));
            body.append('file', files[index]);
            await api(`/products/${createdProduct.id}/images`, {method: 'POST', body}); createdProduct.uploaded = index + 1;
        }
        createdProduct = null; event.target.reset(); $('#imageSelection').replaceChildren();
        message('#formMessage', 'Product and images added to the collection.', 'success'); page = 0; await loadProducts();
    } catch (error) { message('#formMessage', error.message + (createdProduct ? ' Product was created; submit again to retry remaining images.' : ''), 'error'); }
    finally { $('#submitButton').disabled = false; }
});
$('#categoryFilters').addEventListener('click', event => {
    const button = event.target.closest('[data-category]'); if (!button) return;
    category = button.dataset.category; page = 0;
    document.querySelectorAll('[data-category]').forEach(item => { item.classList.toggle('active', item === button); item.setAttribute('aria-pressed', item === button); });
    loadProducts();
});
$('#refreshButton').addEventListener('click', loadProducts);
$('#previousPage').addEventListener('click', () => { page--; loadProducts(); });
$('#nextPage').addEventListener('click', () => { page++; loadProducts(); });
$('#year').textContent = new Date().getFullYear();
updateAccount(); loadProducts(); loadBag().catch(error => toast(`Couldn't sync your bag. ${error.message}`));
if (location.pathname === '/checkout/success') {
    if (!token) { guestBag = []; saveGuestBag(); }
    sessionStorage.removeItem('oa-checkout');
    loadBag().catch(() => {}); toast('Checkout returned successfully. Payment confirmation may take a moment; check your email or account orders.');
} else if (location.pathname === '/checkout/cancel') toast('Checkout cancelled. Your bag is still here.');
