package com.ownattitude.shop.service.product;

import com.ownattitude.shop.dto.ProductDto;
import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.ProductImage;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductImageType;
import com.ownattitude.shop.exceptions.ResourceNotFoundException;
import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.repository.storage.ImageStorageRepository;
import com.ownattitude.shop.service.image.IProductImageService;
import com.ownattitude.shop.request.AddProductImageRequest;
import com.ownattitude.shop.request.UpdateProductRequest;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

/**
 * Exercises the product detail cache through its public service boundary against real Redis and PostgreSQL.
 */
@SpringBootTest(properties = {
    "spring.jpa.hibernate.ddl-auto=validate",
    "spring.flyway.enabled=true",
    "spring.jpa.properties.hibernate.generate_statistics=true"
})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@Import(ProductDetailCacheIntegrationTest.InterleavingReader.class)
class ProductDetailCacheIntegrationTest {
    private static final String CACHE_NAME = "product-detail-v1";

    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:8-alpine"))
        .withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @Autowired private ProductService service;
    @Autowired private ProductRepository products;
    @Autowired private IProductImageService imageService;
    @Autowired private CacheManager cacheManager;
    @Autowired private StringRedisTemplate redisTemplate;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private InterleavingReader interleavingReader;
    @MockitoBean private ImageStorageRepository imageStorage;

    private UUID productId;

    @BeforeEach
    void cleanAndSeed() {
        cacheManager.getCache(CACHE_NAME).clear();
        jdbc.update("DELETE FROM product_images");
        jdbc.update("DELETE FROM products");
        Product product = Product.builder()
            .name("Cache test tee")
            .price(new BigDecimal("24.90"))
            .size(com.ownattitude.shop.enums.ProductSize.MEDIUM)
            .weight(new BigDecimal("0.25"))
            .stock(7)
            .description("Initial description")
            .category(ProductCategory.TSHIRT)
            .build();
        product.addImage(ProductImage.builder()
            .type(ProductImageType.GALLERY)
            .fileName("gallery.webp")
            .fileType("image/webp")
            .altText("Gallery")
            .sortOrder(0)
            .build());
        productId = products.saveAndFlush(product).getId();
        entityManagerFactory.unwrap(SessionFactory.class).getStatistics().clear();
    }

    @AfterEach
    void clean() {
        if (redis.isRunning()) {
            cacheManager.getCache(CACHE_NAME).clear();
        }
        jdbc.update("DELETE FROM product_images");
        jdbc.update("DELETE FROM products");
    }

    @Test
    @Order(1)
    void coldReadLoadsFromDatabaseAndWritesNamespacedUuidKeyWithThirtySecondTtl() {
        var detail = service.getProductById(productId);

        assertThat(detail.getName()).isEqualTo("Cache test tee");
        assertThat(detail.getImages()).hasSize(1);
        assertThat(entityManagerFactory.unwrap(SessionFactory.class).getStatistics().getPrepareStatementCount())
            .isPositive();
        assertCachedWithTtl(productId);
    }

    @Test
    @Order(2)
    void warmReadReturnsSameNestedDtoWithoutAnotherRepositoryRead() {
        var cold = service.getProductById(productId);
        long statementsAfterColdRead = entityManagerFactory.unwrap(SessionFactory.class)
            .getStatistics().getPrepareStatementCount();

        var hit = service.getProductById(productId);

        assertThat(hit).usingRecursiveComparison().isEqualTo(cold);
        assertThat(hit.getImages()).hasSize(1);
        assertThat(entityManagerFactory.unwrap(SessionFactory.class).getStatistics().getPrepareStatementCount())
            .isEqualTo(statementsAfterColdRead);
    }

    @Test
    @Order(3)
    void missingProductIsNotCached() {
        UUID missingId = UUID.randomUUID();

        for (int attempt = 0; attempt < 2; attempt++) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.getProductById(missingId))
                .isInstanceOf(RuntimeException.class);
        }

        assertThat(redisTemplate.hasKey(cacheKey(missingId))).isFalse();
    }

    @Test
    @Order(4)
    void cachedValueExpiresAfterConfiguredLifetimeAndNextReadRefreshesFromDatabase() throws InterruptedException {
        service.getProductById(productId);
        assertCachedWithTtl(productId);
        long expiryDeadline = System.nanoTime() + Duration.ofSeconds(35).toNanos();
        while (Boolean.TRUE.equals(redisTemplate.hasKey(cacheKey(productId)))
            && System.nanoTime() < expiryDeadline) {
            Thread.sleep(Duration.ofMillis(200).toMillis());
        }
        assertThat(redisTemplate.hasKey(cacheKey(productId))).isFalse();

        jdbc.update("UPDATE products SET name = ? WHERE id = ?", "Refreshed after expiry", productId);
        var refreshed = service.getProductById(productId);

        assertThat(refreshed.getName()).isEqualTo("Refreshed after expiry");
        assertCachedWithTtl(productId);
        long statementsAfterRefresh = entityManagerFactory.unwrap(SessionFactory.class)
            .getStatistics().getPrepareStatementCount();
        assertThat(service.getProductById(productId)).usingRecursiveComparison().isEqualTo(refreshed);
        assertThat(entityManagerFactory.unwrap(SessionFactory.class).getStatistics().getPrepareStatementCount())
            .isEqualTo(statementsAfterRefresh);
    }

    @Test
    @Order(5)
    void transactionRollbackDoesNotPublishAnEvictionButCommitDoes() {
        var initial = service.getProductById(productId);
        assertThat(redisTemplate.hasKey(cacheKey(productId))).isTrue();
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);

        transactions.executeWithoutResult(status -> {
            service.replaceProduct(productRequest("Rolled back"), productId);
            assertThat(service.getProductById(productId).getName()).isEqualTo("Rolled back");
            status.setRollbackOnly();
        });
        assertThat(redisTemplate.hasKey(cacheKey(productId))).isTrue();
        long statementsAfterRollback = entityManagerFactory.unwrap(SessionFactory.class)
            .getStatistics().getPrepareStatementCount();
        assertThat(service.getProductById(productId).getName()).isEqualTo(initial.getName());
        assertThat(entityManagerFactory.unwrap(SessionFactory.class).getStatistics().getPrepareStatementCount())
            .isEqualTo(statementsAfterRollback);

        transactions.executeWithoutResult(status -> {
            service.replaceProduct(productRequest("Committed"), productId);
        });
        assertThat(redisTemplate.hasKey(cacheKey(productId))).isFalse();
        long statementsBeforeCommittedReload = entityManagerFactory.unwrap(SessionFactory.class)
            .getStatistics().getPrepareStatementCount();
        assertThat(service.getProductById(productId).getName()).isEqualTo("Committed");
        assertThat(entityManagerFactory.unwrap(SessionFactory.class).getStatistics().getPrepareStatementCount())
            .isGreaterThan(statementsBeforeCommittedReload);
        assertCachedWithTtl(productId);
    }

    @Test
    @Order(6)
    void coldReadInsideRolledBackTransactionDoesNotPublishUncommittedDetail() {
        cacheManager.getCache(CACHE_NAME).evict(productId);
        TransactionTemplate transactions = new TransactionTemplate(transactionManager);

        transactions.executeWithoutResult(status -> {
            service.replaceProduct(productRequest("Uncommitted"), productId);
            assertThat(service.getProductById(productId).getName()).isEqualTo("Uncommitted");
            status.setRollbackOnly();
        });

        assertThat(redisTemplate.hasKey(cacheKey(productId))).isFalse();
        assertThat(service.getProductById(productId).getName()).isEqualTo("Cache test tee");
        assertCachedWithTtl(productId);
    }

    @Test
    @Order(7)
    void productUpdateEvictsOnlyItsOwnCachedDetail() {
        UUID otherId = products.saveAndFlush(product("Other product")).getId();
        service.getProductById(productId);
        service.getProductById(otherId);

        // Use the public mutation API; replacing via the API must invalidate the selected detail.
        service.replaceProduct(productRequest("Updated product"), productId);

        assertThat(service.getProductById(productId).getName()).isEqualTo("Updated product");
        assertThat(redisTemplate.hasKey(cacheKey(otherId))).isTrue();
    }

    @Test
    @Order(8)
    void patchAndDeleteEvictOnlyTheTargetedProductDetail() {
        UUID otherId = products.saveAndFlush(product("Other product")).getId();
        service.getProductById(productId);
        service.getProductById(otherId);

        UpdateProductRequest patch = new UpdateProductRequest();
        patch.setName("Patched product");
        service.patchProduct(patch, productId);

        assertThat(redisTemplate.hasKey(cacheKey(productId))).isFalse();
        assertThat(redisTemplate.hasKey(cacheKey(otherId))).isTrue();
        assertThat(service.getProductById(productId).getName()).isEqualTo("Patched product");

        service.deleteProductById(productId);
        assertThat(redisTemplate.hasKey(cacheKey(productId))).isFalse();
        assertThat(redisTemplate.hasKey(cacheKey(otherId))).isTrue();
    }

    @Test
    @Order(9)
    void imageUploadAndDeleteEvictOnlyTheAffectedProductDetail() {
        UUID otherId = products.saveAndFlush(product("Other product")).getId();
        service.getProductById(productId);
        service.getProductById(otherId);

        AddProductImageRequest request = new AddProductImageRequest();
        request.setType(ProductImageType.GALLERY);
        request.setAltText("New image");
        request.setSortOrder(1);
        var upload = imageService.upload(productId, request,
            new MockMultipartFile("file", "new.webp", "image/webp", new byte[]{1, 2, 3}));

        assertThat(service.getProductById(productId).getImages())
            .extracting(image -> image.getId())
            .contains(upload.getId());
        assertThat(redisTemplate.hasKey(cacheKey(otherId))).isTrue();

        imageService.delete(productId, upload.getId());

        assertThat(service.getProductById(productId).getImages())
            .extracting(image -> image.getId())
            .doesNotContain(upload.getId());
        assertThat(redisTemplate.hasKey(cacheKey(otherId))).isTrue();
        verify(imageStorage).delete("products/" + productId + "/images/" + upload.getId());
    }

    @Test
    @Order(100)
    void redisConnectionOutageFallsBackToDatabaseReadAndDoesNotBreakWriteOrEviction() {
        redis.stop();
        assertThat(service.getProductById(productId).getName()).isEqualTo("Cache test tee");

        service.replaceProduct(productRequest("Updated while Redis is down"), productId);

        assertThat(products.findById(productId).orElseThrow().getName())
            .isEqualTo("Updated while Redis is down");
        assertThat(service.getProductById(productId).getName()).isEqualTo("Updated while Redis is down");
    }

    @Test
    @Order(10)
    void serializationFailureIsNotSilentlyTreatedAsCacheMiss() {
        redisTemplate.opsForValue().set(cacheKey(productId), "not a ProductDto");

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.getProductById(productId))
            .isInstanceOf(RuntimeException.class);
    }

    @Test
    @Order(11)
    void deleteBetweenDatabaseReadAndCachePopulationDoesNotResurrectProduct() {
        UUID id = productId;
        assertThat(redisTemplate.hasKey(cacheKey(id))).isFalse();

        var overlappingRead = interleavingReader.read(id, () -> {
            service.deleteProductById(id);
            assertThat(products.existsById(id)).isFalse();
            assertThat(redisTemplate.hasKey(cacheKey(id))).isFalse();
        });

        assertThat(overlappingRead.getName()).isEqualTo("Cache test tee");
        assertThat(redisTemplate.hasKey(cacheKey(id))).isFalse();
        assertThatThrownBy(() -> service.getProductById(id))
            .isInstanceOf(ResourceNotFoundException.class);
    }

    static class InterleavingReader {
        private final ProductService service;
        private final TransactionTemplate transactions;

        InterleavingReader(ProductService service, PlatformTransactionManager transactionManager) {
            this.service = service;
            this.transactions = new TransactionTemplate(transactionManager);
        }

        @Cacheable(cacheNames = CACHE_NAME, key = "#p0", cacheResolver = "productCacheResolver")
        public ProductDto read(UUID id, Runnable afterRead) {
            // The real service bypasses its own cache inside a transaction. Hold its snapshot
            // until the deletion has committed, before this outer invocation populates Redis.
            ProductDto snapshot = transactions.execute(status -> service.getProductById(id));
            afterRead.run();
            return snapshot;
        }
    }

    private void assertCachedWithTtl(UUID id) {
        String key = cacheKey(id);
        assertThat(redisTemplate.keys("ownattitude:product-detail-v1::*"))
            .as("actual Redis keys in the product-detail namespace")
            .contains(key);
        assertThat(redisTemplate.hasKey(key)).isTrue();
        Long ttl = redisTemplate.getExpire(key, TimeUnit.SECONDS);
        assertThat(ttl).isNotNull().isBetween(1L, 30L);
    }

    private static String cacheKey(UUID id) {
        return "ownattitude:product-detail-v1::" + id;
    }

    private static Product product(String name) {
        return Product.builder()
            .name(name)
            .price(new BigDecimal("24.90"))
            .size(com.ownattitude.shop.enums.ProductSize.MEDIUM)
            .weight(new BigDecimal("0.25"))
            .stock(7)
            .description("Initial description")
            .category(ProductCategory.TSHIRT)
            .build();
    }

    private static com.ownattitude.shop.request.AddProductRequest productRequest(String name) {
        var request = new com.ownattitude.shop.request.AddProductRequest();
        request.setName(name);
        request.setPrice(new BigDecimal("24.90"));
        request.setSize(com.ownattitude.shop.enums.ProductSize.MEDIUM);
        request.setWeight(new BigDecimal("0.25"));
        request.setStock(7);
        request.setDescription("Initial description");
        request.setCategory(ProductCategory.TSHIRT);
        return request;
    }
}
