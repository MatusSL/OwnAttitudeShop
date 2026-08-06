package com.ownattitude.shop.service;

import com.ownattitude.shop.repository.ProductRepository;
import com.ownattitude.shop.repository.ProductVariantRepository;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class ProductService {
    private final ProductRepository productRepository;
    private final ProductVariantRepository productVariantRepository;
}
