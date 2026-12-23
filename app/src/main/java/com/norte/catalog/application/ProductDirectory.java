package com.norte.catalog.application;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.norte.catalog.Products;
import com.norte.catalog.Products.Item;
import com.norte.catalog.domain.Product;
import com.norte.catalog.domain.Product.Details;
import com.norte.catalog.domain.ProductRepository;
import com.norte.shared.application.search.SearchProvider;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link Products} sobre el catálogo del tenant. */
@Service
class ProductDirectory implements Products {

	private final ProductRepository products;

	ProductDirectory(ProductRepository products) {
		this.products = products;
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, Item> find(Collection<UUID> ids) {
		Set<UUID> known = ids.stream().filter(Objects::nonNull).collect(Collectors.toSet());
		return known.isEmpty() ? Map.of()
				: products.findAllById(known)
					.stream()
					.map(ProductDirectory::toItem)
					.collect(Collectors.toMap(Item::id, Function.identity()));
	}

	@Override
	@Transactional(readOnly = true)
	public List<Item> searchStocked(String query, int limit) {
		return products.searchStocked(query == null ? "%" : SearchProvider.like(query), Limit.of(limit))
			.stream()
			.map(ProductDirectory::toItem)
			.toList();
	}

	private static Item toItem(Product product) {
		Details details = product.details();
		return new Item(product.id(), details.reference(), details.name(), details.unit().code(),
				details.kind() == Product.Kind.PRODUCT);
	}

}
