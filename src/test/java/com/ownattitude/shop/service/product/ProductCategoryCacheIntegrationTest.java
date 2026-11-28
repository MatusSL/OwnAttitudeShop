package com.ownattitude.shop.service.product;

import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.ProductImage;
import com.ownattitude.shop.enums.ProductCategory;
import com.ownattitude.shop.enums.ProductImageType;
import com.ownattitude.shop.repository.ProductRepository;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Category cache acceptance tests against real PostgreSQL and Redis. */
@SpringBootTest(properties = {
    "spring.jpa.hibernate.ddl-auto=validate",
    "spring.flyway.enabled=true",
    "spring.jpa.properties.hibernate.generate_statistics=true"
})
@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ProductCategoryCacheIntegrationTest {
    private static final String CACHE = "product-category-v1";
    private static final String PRODUCT_LIST_CACHE = "product-list-v1";

    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");
    @Container
    static final GenericContainer<?> redis =
        new GenericContainer<>(DockerImageName.parse("redis:8-alpine")).withExposedPorts(6379);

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
    @Autowired private JdbcTemplate jdbc;
    @Autowired private StringRedisTemplate redisTemplate;
    @Autowired private EntityManagerFactory entityManagerFactory;

    @BeforeEach
    void cleanAndSeed() {
        redisTemplate.delete(redisTemplate.keys("ownattitude:" + CACHE + "::*"));
        redisTemplate.delete(redisTemplate.keys("ownattitude:" + PRODUCT_LIST_CACHE + "::*"));
        jdbc.update("DELETE FROM product_images");
        jdbc.update("DELETE FROM products");
        addProduct("Tee", ProductCategory.TSHIRT, ProductImageType.FRONT_COVER);
        addProduct("Hoodie", ProductCategory.HOODIE, null);
        entityManagerFactory.unwrap(SessionFactory.class).getStatistics().clear();
    }

    @Test
    @Order(1)
    void defaultPageCachesTypedDtoAtStableKeyAndSkipsSqlOnHit() {
        var cold = service.getAllProductsByCategory(ProductCategory.TSHIRT, 0, 30);
        long sqlAfterCold = sqlCount();

        var hit = service.getAllProductsByCategory(ProductCategory.TSHIRT, 0, 30);

        assertThat(hit).usingRecursiveComparison().isEqualTo(cold);
        assertThat(sqlCount()).isEqualTo(sqlAfterCold);
        assertThat(hit.getPage()).isZero();
        assertThat(hit.getSize()).isEqualTo(30);
        assertThat(hit.getTotalElements()).isEqualTo(1);
        assertThat(hit.getTotalPages()).isEqualTo(1);
        assertThat(hit.getContent()).hasSize(1);
        assertThat(hit.getContent().getFirst().getProduct().getName()).isEqualTo("Tee");
        assertThat(hit.getContent().getFirst().getFrontImageDto().getType())
            .isEqualTo(ProductImageType.FRONT_COVER);
        assertThat(hit.getContent().getFirst().getFrontImageDto().getContentUrl()).contains("/images/");
        assertThat(hit.getContent().getFirst().getBackImageDto()).isNull();

        String key = key(ProductCategory.TSHIRT, 0, 30);
        assertThat(redisTemplate.hasKey(key)).isTrue();
        assertThat(redisTemplate.getExpire(key, TimeUnit.SECONDS)).isBetween(1L, 30L);
        assertThat(redisTemplate.opsForValue().get(key)).contains("\"content\"").contains("\"page\":0");
    }

    @Test
    @Order(2)
    void categoriesAndPaginationHaveIndependentResultsAndNonDefaultRequestsQueryDatabase() {
        var tshirts = service.getAllProductsByCategory(ProductCategory.TSHIRT, 0, 30);
        long afterDefault = sqlCount();
        var jackets = service.getAllProductsByCategory(ProductCategory.HOODIE, 0, 30);

        assertThat(jackets.getContent()).extracting(row -> row.getProduct().getName()).containsExactly("Hoodie");
        assertThat(sqlCount()).isGreaterThan(afterDefault);
        long afterOtherCategory = sqlCount();
        var nonDefault = service.getAllProductsByCategory(ProductCategory.TSHIRT, 0, 1);
        assertThat(nonDefault.getContent()).hasSize(1);
        assertThat(sqlCount()).isGreaterThan(afterOtherCategory);
        assertThat(redisTemplate.hasKey(key(ProductCategory.TSHIRT, 0, 1))).isFalse();
        assertThat(redisTemplate.hasKey(key(ProductCategory.TSHIRT, 0, 30))).isTrue();
        assertThat(tshirts.getContent().getFirst().getProduct().getName()).isEqualTo("Tee");
    }

    @Test
    @Order(3)
    void categoryMoveAppearsInBothCategoriesOnceOldPageEntriesExpire() {
        service.getAllProductsByCategory(ProductCategory.TSHIRT, 0, 30);
        service.getAllProductsByCategory(ProductCategory.HOODIE, 0, 30);
        jdbc.update("UPDATE products SET category=?::product_category WHERE name=?",
            ProductCategory.HOODIE.name(), "Tee");
        redisTemplate.expire(key(ProductCategory.TSHIRT, 0, 30), Duration.ofMillis(100));
        redisTemplate.expire(key(ProductCategory.HOODIE, 0, 30), Duration.ofMillis(100));
        awaitKeyExpiry(key(ProductCategory.TSHIRT, 0, 30));
        awaitKeyExpiry(key(ProductCategory.HOODIE, 0, 30));

        assertThat(service.getAllProductsByCategory(ProductCategory.TSHIRT, 0, 30).getContent()).isEmpty();
        assertThat(service.getAllProductsByCategory(ProductCategory.HOODIE, 0, 30).getContent())
            .extracting(row -> row.getProduct().getName()).containsExactlyInAnyOrder("Hoodie", "Tee");
    }

    @Test
    @Order(5)
    void defaultProductListCachesTypedResponseAtStableKeyAndSkipsSqlOnHit() {
        var cold = service.getAllProducts(0, 30);
        long sqlAfterCold = sqlCount();

        var hit = service.getAllProducts(0, 30);

        assertThat(hit).usingRecursiveComparison().isEqualTo(cold);
        assertThat(sqlCount()).isEqualTo(sqlAfterCold);
        assertThat(hit.getPage()).isZero();
        assertThat(hit.getSize()).isEqualTo(30);
        assertThat(hit.getTotalElements()).isEqualTo(2);
        assertThat(hit.getContent()).extracting(row -> row.getProduct().getName())
            .containsExactlyInAnyOrder("Tee", "Hoodie");

        String key = productListKey(0, 30);
        assertThat(redisTemplate.hasKey(key)).isTrue();
        assertThat(redisTemplate.getExpire(key, TimeUnit.SECONDS)).isBetween(1L, 30L);
        assertThat(redisTemplate.opsForValue().get(key))
            .contains("\"content\"", "\"page\":0", "\"totalElements\":2");
    }

    @Test
    @Order(6)
    void productListNamespaceIsSeparateFromCategoryAndNonDefaultPaginationBypassesCache() {
        var list = service.getAllProducts(0, 30);
        var category = service.getAllProductsByCategory(ProductCategory.TSHIRT, 0, 30);

        assertThat(list.getContent()).extracting(row -> row.getProduct().getName())
            .containsExactlyInAnyOrder("Tee", "Hoodie");
        assertThat(category.getContent()).extracting(row -> row.getProduct().getName())
            .containsExactly("Tee");
        assertThat(redisTemplate.hasKey(productListKey(0, 30))).isTrue();
        assertThat(redisTemplate.hasKey(key(ProductCategory.TSHIRT, 0, 30))).isTrue();

        long afterDefaults = sqlCount();
        assertThat(service.getAllProducts(0, 30).getContent()).hasSize(2);
        assertThat(service.getAllProductsByCategory(ProductCategory.TSHIRT, 0, 30).getContent()).hasSize(1);
        assertThat(sqlCount()).isEqualTo(afterDefaults);

        assertThat(service.getAllProducts(0, 12).getContent()).hasSize(2);
        assertThat(sqlCount()).isGreaterThan(afterDefaults);
        long afterSizeTwelve = sqlCount();
        service.getAllProducts(0, 12);
        assertThat(sqlCount()).isGreaterThan(afterSizeTwelve);
        assertThat(redisTemplate.hasKey(productListKey(0, 12))).isFalse();

        long beforeSecondPage = sqlCount();
        assertThat(service.getAllProducts(1, 30).getContent()).isEmpty();
        assertThat(sqlCount()).isGreaterThan(beforeSecondPage);
        assertThat(redisTemplate.hasKey(productListKey(1, 30))).isFalse();

        long beforeInvalid = sqlCount();
        assertThatThrownBy(() -> service.getAllProducts(0, 31))
            .isInstanceOf(ResponseStatusException.class);
        assertThat(sqlCount()).isEqualTo(beforeInvalid);
        assertThat(redisTemplate.hasKey(productListKey(0, 31))).isFalse();
    }

    @Test
    @Order(7)
    void productListRefreshesFromDatabaseAfterRealKeyExpiry() {
        var cold = service.getAllProducts(0, 30);
        assertThat(cold.getContent()).extracting(row -> row.getProduct().getName()).contains("Tee");

        String key = productListKey(0, 30);
        assertThat(redisTemplate.getExpire(key, TimeUnit.SECONDS)).isBetween(25L, 30L);

        jdbc.update("UPDATE products SET name=? WHERE name=?", "Refreshed Tee", "Tee");
        redisTemplate.expire(key, Duration.ofMillis(100));
        awaitKeyExpiry(key);

        long beforeRefresh = sqlCount();
        var refreshed = service.getAllProducts(0, 30);

        assertThat(refreshed.getContent()).extracting(row -> row.getProduct().getName())
            .contains("Refreshed Tee");
        assertThat(sqlCount()).isGreaterThan(beforeRefresh);
        assertThat(redisTemplate.hasKey(key)).isTrue();
    }

    @Test
    @Order(100)
    void redisConnectivityFailureFallsBackToPostgres() {
        redis.stop();
        assertThat(service.getAllProductsByCategory(ProductCategory.TSHIRT, 0, 30).getContent())
            .extracting(row -> row.getProduct().getName()).containsExactly("Tee");
        assertThat(service.getAllProducts(0, 30).getContent())
            .extracting(row -> row.getProduct().getName()).containsExactlyInAnyOrder("Tee", "Hoodie");
    }

    @Test
    @Order(4)
    void malformedCachedValueIsNotSilentlyTreatedAsDatabaseMiss() {
        redisTemplate.opsForValue().set(key(ProductCategory.TSHIRT, 0, 30), "malformed");

        assertThatThrownBy(() -> service.getAllProductsByCategory(ProductCategory.TSHIRT, 0, 30))
            .isInstanceOf(RuntimeException.class);
    }

    private long sqlCount() {
        return entityManagerFactory.unwrap(SessionFactory.class).getStatistics().getPrepareStatementCount();
    }

    private void awaitKeyExpiry(String key) {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (Boolean.TRUE.equals(redisTemplate.hasKey(key)) && System.nanoTime() < deadline) {
            try {
                Thread.sleep(20);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }
        assertThat(redisTemplate.hasKey(key)).isFalse();
    }

    private void addProduct(String name, ProductCategory category, ProductImageType coverType) {
        Product product = Product.builder().name(name).price(new BigDecimal("24.90"))
            .size(com.ownattitude.shop.enums.ProductSize.MEDIUM).weight(new BigDecimal("0.25"))
            .stock(7).description("Category cache fixture").category(category).build();
        if (coverType != null) {
            product.addImage(ProductImage.builder().type(coverType).fileName("cover.webp")
                .fileType("image/webp").altText("Cover").sortOrder(0).build());
        }
        products.saveAndFlush(product);
    }

    private static String key(ProductCategory category, int page, int size) {
        return "ownattitude:" + CACHE + "::" + category.name() + ":" + page + ":" + size;
    }

    private static String productListKey(int page, int size) {
        return "ownattitude:" + PRODUCT_LIST_CACHE + "::" + page + ":" + size;
    }
}
