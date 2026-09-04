package com.ownattitude.shop;

import com.jayway.jsonpath.JsonPath;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.ProductImage;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductImageType;
import com.ownattitude.shop.enums.ProductSize;
import com.ownattitude.shop.repository.ProductImageRepository;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.repository.storage.ImageStorageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ActiveProfiles("e2e")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ProductApiEndToEndTests {

    private static final String PRODUCTS_PATH = "/api/v1/products";

    @LocalServerPort
    private int port;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private ProductImageRepository productImageRepository;

    @MockitoBean
    private ImageStorageRepository imageStorageRepository;

    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void clearDatabase() {
        productRepository.deleteAll();
    }

    @Test
    void listsNoProductsWhenCatalogIsEmpty() throws Exception {
        HttpResponse<String> response = send("GET", PRODUCTS_PATH + "/", null);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        assertThat(JsonPath.<String>read(response.body(), "$.status")).isEqualTo("200 OK");
        assertThat(JsonPath.<Integer>read(response.body(), "$.data.length()")).isZero();
        assertThat(JsonPath.<String>read(response.body(), "$.message")).isEqualTo("success");
    }

    @Test
    void servesProductTestUi() throws Exception {
        HttpResponse<String> response = send("GET", "/", null);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(value ->
                assertThat(value).contains("text/html")
        );
        assertThat(response.body()).contains(
                "Product API playground",
                "id=\"productForm\"",
                "id=\"productImages\""
        );
    }

    @Test
    void listsProductsWithTheirCoverImage() throws Exception {
        Product first = saveProduct("Core Tee", ProductCategory.TSHIRT, 12);
        addImage(first, ProductImageType.GALLERY, 2, "Back view");
        addImage(first, ProductImageType.COVER, 0, "Front cover");
        productRepository.saveAndFlush(first);
        saveProduct("Logo Cap", ProductCategory.CAP, 8);

        HttpResponse<String> response = send("GET", PRODUCTS_PATH + "/", null);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        assertThat(JsonPath.<String>read(response.body(), "$.status")).isEqualTo("200 OK");
        assertThat(JsonPath.<String>read(response.body(), "$.message")).isEqualTo("success");
        assertThat(JsonPath.<Integer>read(response.body(), "$.data.length()")).isEqualTo(2);
        assertThat(JsonPath.<List<String>>read(response.body(),
                "$.data[?(@.product.name == 'Core Tee')].productImage.type"))
                .contains("COVER");
    }

    @Test
    void getsOneProductWithAllImagesOrderedBySortOrder() throws Exception {
        Product product = saveProduct("Core Hoodie", ProductCategory.HOODIE, 5);
        addImage(product, ProductImageType.GALLERY, 20, "Detail");
        addImage(product, ProductImageType.COVER, 0, "Cover");
        productRepository.saveAndFlush(product);

        HttpResponse<String> response = send("GET", PRODUCTS_PATH + "/" + product.getId(), null);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        assertThatCode(() -> JsonPath.parse(response.body()))
                .as("the product response should be valid, finite JSON")
                .doesNotThrowAnyException();
        assertThat(JsonPath.<String>read(response.body(), "$.data.id"))
                .isEqualTo(product.getId().toString());
        assertThat(JsonPath.<String>read(response.body(), "$.data.name")).isEqualTo("Core Hoodie");
        assertThat(JsonPath.<String>read(response.body(), "$.data.images[0].type")).isEqualTo("COVER");
        assertThat(JsonPath.<String>read(response.body(), "$.data.images[1].type")).isEqualTo("GALLERY");
    }

    @Test
    void returnsNotFoundForUnknownProduct() throws Exception {
        UUID missingId = UUID.randomUUID();

        HttpResponse<String> response = send("GET", PRODUCTS_PATH + "/" + missingId, null);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.NOT_FOUND.value());
        assertThat(JsonPath.<String>read(response.body(), "$.status")).isEqualTo("404 NOT_FOUND");
        assertThat(JsonPath.<Object>read(response.body(), "$.data")).isNull();
        assertThat(JsonPath.<String>read(response.body(), "$.message"))
                .isEqualTo("Product with id " + missingId + " not found");
    }

    @Test
    void filtersProductsByCategory() throws Exception {
        Product tee = saveProduct("Core Tee", ProductCategory.TSHIRT, 12);
        addImage(tee, ProductImageType.COVER, 0, "Core Tee cover");
        productRepository.saveAndFlush(tee);
        saveProduct("Logo Cap", ProductCategory.CAP, 8);

        HttpResponse<String> response = send("GET", PRODUCTS_PATH + "/category/TSHIRT", null);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        assertThat(JsonPath.<Integer>read(response.body(), "$.data.length()")).isEqualTo(1);
        assertThat(JsonPath.<String>read(response.body(), "$.data[0].product.name")).isEqualTo("Core Tee");
        assertThat(JsonPath.<String>read(response.body(), "$.data[0].product.category")).isEqualTo("TSHIRT");
        assertThat(JsonPath.<String>read(response.body(), "$.data[0].productImage.type")).isEqualTo("COVER");
        String coverId = JsonPath.read(response.body(), "$.data[0].productImage.id");
        assertThat(JsonPath.<String>read(response.body(), "$.data[0].productImage.contentUrl"))
                .endsWith("/products/" + tee.getId() + "/images/"
                        + coverId + "/content");
    }

    @Test
    void createsAndPersistsAProduct() throws Exception {
        String body = """
                {
                  "name": "New Sweatpants",
                  "price": 79.90,
                  "size": "LARGE",
                  "weight": 0.65,
                  "stock": 7,
                  "description": "Heavyweight cotton",
                  "category": "SWEATPANTS"
                }
                """;

        HttpResponse<String> response = send("POST", PRODUCTS_PATH + "/", body);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.CREATED.value());
        assertThat(productRepository.findAll()).singleElement().satisfies(product -> {
            assertThat(product.getName()).isEqualTo("New Sweatpants");
            assertThat(product.getStock()).isEqualTo(7);
            assertThat(JsonPath.<String>read(response.body(), "$.data.id"))
                    .isEqualTo(product.getId().toString());
        });
    }

    @Test
    void uploadsProductImageAsMultipartContent() throws Exception {
        Product product = saveProduct("Image product", ProductCategory.TSHIRT, 4);

        HttpResponse<String> response = sendMultipartImage(product.getId());

        assertThat(response.statusCode()).isEqualTo(HttpStatus.CREATED.value());
        ProductImage storedMetadata = productImageRepository.findAll().getFirst();
        assertThat(storedMetadata.getType()).isEqualTo(ProductImageType.COVER);
        assertThat(storedMetadata.getFileName()).isEqualTo("cover.webp");
        assertThat(storedMetadata.getFileType()).isEqualTo("image/webp");
        assertThat(storedMetadata.getAltText()).isEqualTo("Front view");
        assertThat(JsonPath.<String>read(response.body(), "$.data.contentUrl"))
                .endsWith("/api/v1/products/" + product.getId() + "/images/"
                        + storedMetadata.getId() + "/content");
        verify(imageStorageRepository).save(
                "products/" + product.getId() + "/images/" + storedMetadata.getId(),
                "image-content".getBytes(StandardCharsets.UTF_8),
                "image/webp"
        );
    }

    @Test
    void servesProductImageContentFromObjectStorage() throws Exception {
        Product product = saveProduct("Image product", ProductCategory.TSHIRT, 4);
        ProductImage image = new ProductImage();
        image.setProduct(product);
        image.setType(ProductImageType.COVER);
        image.setFileName("cover.webp");
        image.setFileType("image/webp");
        image.setAltText("Front view");
        image.setSortOrder(0);
        image = productImageRepository.saveAndFlush(image);
        when(imageStorageRepository.get("products/" + product.getId() + "/images/" + image.getId()))
                .thenReturn(new ImageStorageRepository.StoredImage(
                        "stored-image".getBytes(StandardCharsets.UTF_8),
                        "image/webp"
                ));

        HttpResponse<String> response = send(
                "GET",
                PRODUCTS_PATH + "/" + product.getId() + "/images/" + image.getId() + "/content",
                null
        );

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        assertThat(response.headers().firstValue("Content-Type")).contains("image/webp");
        assertThat(response.headers().firstValue("Cache-Control")).hasValueSatisfying(value ->
                assertThat(value).contains("max-age=2592000", "public")
        );
        assertThat(response.body()).isEqualTo("stored-image");
    }

    @Test
    void updatesEveryEditableProductField() throws Exception {
        Product product = saveProduct("Old name", ProductCategory.HAT, 3);
        String body = """
                {
                  "name": "Updated Hat",
                  "price": 44.50,
                  "size": "XLARGE",
                  "weight": 0.30,
                  "stock": 19,
                  "description": "Updated description",
                  "category": "ACCESSORY"
                }
                """;

        HttpResponse<String> response = send("PATCH", PRODUCTS_PATH + "/" + product.getId(), body);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        Product updated = productRepository.findById(product.getId()).orElseThrow();
        assertThat(updated.getName()).isEqualTo("Updated Hat");
        assertThat(updated.getPrice()).isEqualByComparingTo("44.50");
        assertThat(updated.getSize()).isEqualTo(ProductSize.XLARGE);
        assertThat(updated.getWeight()).isEqualByComparingTo("0.30");
        assertThat(updated.getStock()).isEqualTo(19);
        assertThat(updated.getDescription()).isEqualTo("Updated description");
        assertThat(updated.getCategory()).isEqualTo(ProductCategory.ACCESSORY);
    }

    @Test
    void returnsNotFoundWhenUpdatingUnknownProduct() throws Exception {
        UUID missingId = UUID.randomUUID();
        String body = """
                {
                  "name": "Missing",
                  "price": 1.00,
                  "size": "SMALL",
                  "weight": 0.10,
                  "stock": 1,
                  "description": "Missing",
                  "category": "ACCESSORY"
                }
                """;

        HttpResponse<String> response = send("PATCH", PRODUCTS_PATH + "/" + missingId, body);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.NOT_FOUND.value());
        assertThat(JsonPath.<String>read(response.body(), "$.status")).isEqualTo("404 NOT_FOUND");
    }

    @Test
    void deletesAnExistingProduct() throws Exception {
        Product product = saveProduct("Delete me", ProductCategory.ACCESSORY, 1);

        HttpResponse<String> response = send("DELETE", PRODUCTS_PATH + "/" + product.getId(), null);

        assertThat(response.statusCode()).isEqualTo(HttpStatus.NO_CONTENT.value());
        assertThat(response.body()).isEmpty();
        assertThat(productRepository.existsById(product.getId())).isFalse();
    }

    private Product saveProduct(String name, ProductCategory category, int stock) {
        Product product = new Product();
        product.setName(name);
        product.setPrice(new BigDecimal("59.90"));
        product.setSize(ProductSize.MEDIUM);
        product.setWeight(new BigDecimal("0.45"));
        product.setStock(stock);
        product.setDescription(name + " description");
        product.setCategory(category);
        return productRepository.saveAndFlush(product);
    }

    private void addImage(Product product, ProductImageType type, int sortOrder, String altText) {
        ProductImage image = new ProductImage();
        image.setType(type);
        image.setFileName("product.jpg");
        image.setFileType("image/jpeg");
        image.setAltText(altText);
        image.setSortOrder(sortOrder);
        product.addImage(image);
    }

    private HttpResponse<String> send(String method, String path, String body) throws Exception {
        HttpRequest.BodyPublisher publisher = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body);
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, publisher)
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> sendMultipartImage(UUID productId) throws Exception {
        String boundary = "OwnAttitudeBoundary";
        String body = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"metadata\"\r\n"
                + "Content-Type: application/json\r\n\r\n"
                + "{\"type\":\"COVER\",\"altText\":\"Front view\",\"sortOrder\":0}\r\n"
                + "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"cover.webp\"\r\n"
                + "Content-Type: image/webp\r\n\r\n"
                + "image-content\r\n"
                + "--" + boundary + "--\r\n";
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://localhost:" + port + PRODUCTS_PATH + "/" + productId + "/images"
                ))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
