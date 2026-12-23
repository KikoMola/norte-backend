package com.norte.catalog.api;

import java.math.BigDecimal;
import java.net.URI;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.UUID;

import com.norte.catalog.application.ProductService;
import com.norte.catalog.application.ProductService.ProductInput;
import com.norte.catalog.application.ProductService.Status;
import com.norte.catalog.domain.Product;
import com.norte.catalog.domain.Product.Details;
import com.norte.contract.api.ProductsApi;
import com.norte.contract.model.AuditEventPageDto;
import com.norte.contract.model.MoneyDto;
import com.norte.contract.model.PageInfoDto;
import com.norte.contract.model.ProductDto;
import com.norte.contract.model.ProductInputDto;
import com.norte.contract.model.ProductKindDto;
import com.norte.contract.model.ProductPageDto;
import com.norte.contract.model.ProductUnitDto;
import com.norte.shared.api.AuditEvents;
import com.norte.shared.api.ETags;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.error.ValidationException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.data.domain.KeysetScrollPosition;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Catálogo de productos y servicios (paso 1.11). */
@RestController
class ProductsController implements ProductsApi {

	private static final String PATH = "/api/v1/products/";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final ProductService products;

	ProductsController(ProductService products) {
		this.products = products;
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_READ)
	public ResponseEntity<ProductPageDto> listProducts(String cursor, Integer limit, String q, String status) {
		Status filter = Status.fromParameter(status == null ? "active" : status)
			.orElseThrow(() -> new InvalidParameterException("Filtro no admitido: " + status));
		Window<Product> window = products.list(q, filter, limit == null ? 25 : limit, decode(cursor));

		var pageInfo = new PageInfoDto(window.hasNext());
		if (window.hasNext() && !window.isEmpty()) {
			pageInfo.setNextCursor(encode((KeysetScrollPosition) window.positionAt(window.size() - 1)));
		}
		return ResponseEntity
			.ok(new ProductPageDto(window.getContent().stream().map(ProductsController::toDto).toList(), pageInfo));
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_EDIT)
	public ResponseEntity<ProductDto> createProduct(ProductInputDto body, UUID idempotencyKey) {
		Product product = products.create(toInput(body));
		return ResponseEntity.created(URI.create(PATH + product.id()))
			.eTag(ETags.of(product.version()))
			.body(toDto(product));
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_READ)
	public ResponseEntity<ProductDto> getProduct(UUID productId) {
		Product product = products.get(productId);
		return ResponseEntity.ok().eTag(ETags.of(product.version())).body(toDto(product));
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_EDIT)
	public ResponseEntity<ProductDto> updateProduct(String ifMatch, UUID productId, ProductInputDto body) {
		Product product = products.update(productId, toInput(body), ETags.parse(ifMatch));
		return ResponseEntity.ok().eTag(ETags.of(product.version())).body(toDto(product));
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_READ)
	public ResponseEntity<AuditEventPageDto> listProductHistory(UUID productId, String cursor, Integer limit) {
		var page = products.history(productId, AuditEvents.before(cursor), limit == null ? 25 : limit);
		return ResponseEntity.ok(AuditEvents.toPage(page));
	}

	private static ProductInput toInput(ProductInputDto body) {
		return new ProductInput(body.getKind() == null ? null : body.getKind().getValue(), body.getReference(),
				body.getName(), body.getDescription(), body.getUnit() == null ? null : body.getUnit().getValue(),
				euros(body.getUnitPrice()), body.getTaxTypeId(), body.getFamilyId(),
				Boolean.TRUE.equals(body.getArchived()));
	}

	/** El precio va en euros; otra moneda es un 422. */
	private static BigDecimal euros(MoneyDto money) {
		if (money == null) {
			return null;
		}
		if (!"EUR".equals(money.getCurrency())) {
			throw ValidationException.of("unitPrice.currency", "currency.unsupported", "El precio va en euros.");
		}
		return new BigDecimal(money.getAmount());
	}

	static ProductDto toDto(Product product) {
		Details details = product.details();
		var dto = new ProductDto(ProductKindDto.fromValue(details.kind().code()), details.reference(), details.name(),
				ProductUnitDto.fromValue(details.unit().code()),
				new MoneyDto(Money.of(details.unitPrice(), Money.EUR).toPlainString(), "EUR"), details.taxTypeId(),
				product.id(), product.createdAt().atOffset(ZoneOffset.UTC),
				product.updatedAt().atOffset(ZoneOffset.UTC));
		dto.setDescription(details.description());
		dto.setFamilyId(details.familyId());
		dto.setArchived(details.archived());
		return dto;
	}

	/** Cursor opaco: JSON en Base64 URL-safe con el nombre y el id de la última fila. El cliente no lo interpreta. */
	static String encode(KeysetScrollPosition position) {
		var payload = new LinkedHashMap<String, Object>();
		payload.put("v", String.valueOf(position.getKeys().get("name")));
		payload.put("id", String.valueOf(position.getKeys().get("id")));
		return Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(payload));
	}

	/** Sin cursor, primera página. Un cursor manipulado es un 400. */
	static ScrollPosition decode(String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return ScrollPosition.keyset();
		}
		try {
			JsonNode node = JSON.readTree(Base64.getUrlDecoder().decode(cursor));
			var keys = new LinkedHashMap<String, Object>();
			keys.put("name", node.path("v").asString());
			keys.put("id", UUID.fromString(node.path("id").asString()));
			return ScrollPosition.forward(keys);
		}
		catch (IllegalArgumentException | JacksonException ex) {
			throw new InvalidParameterException("El cursor no es válido para esta consulta.");
		}
	}

}
