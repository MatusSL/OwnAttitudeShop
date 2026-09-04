const API_URL = "/api/v1/products";

const productForm = document.querySelector("#productForm");
const submitButton = document.querySelector("#submitButton");
const refreshButton = document.querySelector("#refreshButton");
const categoryFilter = document.querySelector("#categoryFilter");
const productImages = document.querySelector("#productImages");
const imageSelection = document.querySelector("#imageSelection");
const productGrid = document.querySelector("#productGrid");
const productCount = document.querySelector("#productCount");
const formMessage = document.querySelector("#formMessage");
const catalogMessage = document.querySelector("#catalogMessage");
const cardTemplate = document.querySelector("#productCardTemplate");

const formatPrice = new Intl.NumberFormat("en-IE", {
    style: "currency",
    currency: "EUR"
});

function showMessage(element, text = "", type = "") {
    element.textContent = text;
    element.className = ("message " + type).trim();
}

async function readApiResponse(response) {
    const payload = await response.json().catch(() => null);
    if (!response.ok) {
        throw new Error(payload?.message || "Request failed with HTTP " + response.status);
    }
    return payload;
}

function renderSelectedImages() {
    imageSelection.replaceChildren();
    [...productImages.files].forEach((file, index) => {
        const row = document.createElement("div");
        row.className = "selected-image";

        const name = document.createElement("span");
        name.textContent = file.name;

        const role = document.createElement("strong");
        role.textContent = index === 0 ? "COVER" : "GALLERY " + index;

        row.append(name, role);
        imageSelection.append(row);
    });
}

async function uploadImage(productId, file, index) {
    const metadata = {
        type: index === 0 ? "COVER" : "GALLERY",
        altText: file.name.replace(/\.[^.]+$/, "").replaceAll(/[-_]/g, " "),
        sortOrder: index
    };
    const body = new FormData();
    body.append("metadata", new Blob([JSON.stringify(metadata)], {type: "application/json"}));
    body.append("file", file);

    return readApiResponse(await fetch(API_URL + "/" + productId + "/images", {
        method: "POST",
        body
    }));
}

function renderProducts(items) {
    productGrid.replaceChildren();
    productCount.textContent = items.length;

    if (items.length === 0) {
        const empty = document.createElement("p");
        empty.className = "empty-state";
        empty.textContent = "No products found. Add the first one using the form.";
        productGrid.append(empty);
        return;
    }

    for (const item of items) {
        const product = item.product ?? item;
        const cover = item.productImage ?? product.images?.[0];
        const card = cardTemplate.content.cloneNode(true);
        const image = card.querySelector(".product-image");
        const placeholder = card.querySelector(".image-placeholder");

        card.querySelector(".product-name").textContent = product.name;
        card.querySelector(".product-description").textContent = product.description;
        card.querySelector(".category-badge").textContent = product.category;
        card.querySelector(".product-price").textContent = formatPrice.format(product.price);
        card.querySelector(".product-stock").textContent =
            product.stock + " in stock · " + product.size;

        if (cover?.contentUrl) {
            image.src = cover.contentUrl;
            image.alt = cover.altText || product.name;
            image.classList.add("visible");
            placeholder.hidden = true;
            image.addEventListener("error", () => {
                image.classList.remove("visible");
                placeholder.hidden = false;
            });
        }

        productGrid.append(card);
    }
}

async function loadProducts() {
    refreshButton.disabled = true;
    showMessage(catalogMessage, "Loading products…");

    try {
        const category = categoryFilter.value;
        const path = category ? API_URL + "/category/" + category : API_URL + "/";
        const payload = await readApiResponse(await fetch(path));
        renderProducts(payload.data ?? []);
        showMessage(catalogMessage);
    } catch (error) {
        renderProducts([]);
        showMessage(catalogMessage, error.message, "error");
    } finally {
        refreshButton.disabled = false;
    }
}

productForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    submitButton.disabled = true;
    showMessage(formMessage, "Saving product…");

    const values = Object.fromEntries(new FormData(productForm));
    const images = [...productImages.files];
    const product = {
        name: values.name,
        category: values.category,
        size: values.size,
        description: values.description,
        price: Number(values.price),
        weight: Number(values.weight),
        stock: Number(values.stock)
    };

    try {
        const createResponse = await readApiResponse(await fetch(API_URL + "/", {
            method: "POST",
            headers: {"Content-Type": "application/json"},
            body: JSON.stringify(product)
        }));
        const productId = createResponse.data.id;
        for (let index = 0; index < images.length; index += 1) {
            showMessage(formMessage, "Uploading image " + (index + 1) + " of " + images.length + "…");
            await uploadImage(productId, images[index], index);
        }
        productForm.reset();
        renderSelectedImages();
        showMessage(formMessage, product.name + " was added.", "success");
        categoryFilter.value = "";
        await loadProducts();
    } catch (error) {
        showMessage(formMessage, error.message, "error");
    } finally {
        submitButton.disabled = false;
    }
});

refreshButton.addEventListener("click", loadProducts);
categoryFilter.addEventListener("change", loadProducts);
productImages.addEventListener("change", renderSelectedImages);
loadProducts();
