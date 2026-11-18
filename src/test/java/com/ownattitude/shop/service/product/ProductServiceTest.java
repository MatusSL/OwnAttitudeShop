package com.ownattitude.shop.service.product;

import com.ownattitude.shop.entity.Product;
import com.ownattitude.shop.entity.ProductImage;
import com.ownattitude.shop.enums.ProductImageType;
import com.ownattitude.shop.model.ProductWithCovers;
import com.ownattitude.shop.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ProductServiceTest {
    @Test
    void catalogKeepsProductsWithMissingCoversAndMapsFrontAndBackSeparately() {
        var repository = mock(ProductRepository.class);
        var service = new ProductService(repository, null);
        ReflectionTestUtils.setField(service, "apiPrefix", "/api/v1");
        var pageable = PageRequest.of(0, 12);
        var product = Product.builder().id(UUID.randomUUID()).name("Own tee").build();
        var front = ProductImage.builder().id(UUID.randomUUID()).product(product)
            .type(ProductImageType.FRONT_COVER).build();
        var back = ProductImage.builder().id(UUID.randomUUID()).product(product)
            .type(ProductImageType.BACK_COVER).build();
        var covered = ProductWithCovers.builder().product(product).frontCover(front).backCover(back).build();
        var uncovered = ProductWithCovers.builder().product(product).build();
        when(repository.findProductWithCoversPage(ProductImageType.FRONT_COVER, ProductImageType.BACK_COVER, pageable))
            .thenReturn(new PageImpl<>(List.of(covered, uncovered), pageable, 2));

        var response = service.getAllProducts(pageable);

        assertThat(response.getContent()).hasSize(2);
        var first = response.getContent().getFirst();
        assertThat(first.getFrontImageDto().getContentUrl())
            .isEqualTo("/api/v1/products/" + product.getId() + "/images/" + front.getId() + "/content");
        assertThat(first.getBackImageDto().getId()).isEqualTo(back.getId());
        assertThat(response.getContent().get(1).getFrontImageDto()).isNull();
        assertThat(response.getContent().get(1).getBackImageDto()).isNull();
    }
}
