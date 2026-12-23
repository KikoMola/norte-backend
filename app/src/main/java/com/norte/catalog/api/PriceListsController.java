package com.norte.catalog.api;

import java.math.BigDecimal;
import java.net.URI;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.norte.catalog.application.PriceListService;
import com.norte.catalog.application.PriceListService.PriceListInput;
import com.norte.catalog.application.PriceListService.PriceListView;
import com.norte.catalog.application.PriceListService.ProductPrice;
import com.norte.catalog.application.PriceListService.RuleInput;
import com.norte.catalog.application.ProductFamilyService;
import com.norte.catalog.application.ProductFamilyService.FamilyInput;
import com.norte.catalog.domain.PriceList;
import com.norte.catalog.domain.PriceList.Rule;
import com.norte.catalog.domain.ProductFamily;
import com.norte.contract.api.PriceListsApi;
import com.norte.contract.model.PartyRefDto;
import com.norte.contract.model.PriceListDto;
import com.norte.contract.model.PriceListInputDto;
import com.norte.contract.model.PriceListRuleDto;
import com.norte.contract.model.PriceListSummaryDto;
import com.norte.contract.model.PriceListSummaryListDto;
import com.norte.contract.model.ProductFamilyDto;
import com.norte.contract.model.ProductFamilyListDto;
import com.norte.contract.model.ProductFamilyListInputDto;
import com.norte.contract.model.ProductPriceDto;
import com.norte.shared.api.Documents;
import com.norte.shared.api.ETags;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.access.Permission;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Familias de productos y tarifas (paso 3.2). */
@RestController
class PriceListsController implements PriceListsApi {

	private final PriceListService lists;

	private final ProductFamilyService families;

	PriceListsController(PriceListService lists, ProductFamilyService families) {
		this.lists = lists;
		this.families = families;
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_READ)
	public ResponseEntity<ProductFamilyListDto> listProductFamilies() {
		return familyList(families.list());
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_EDIT)
	public ResponseEntity<ProductFamilyListDto> replaceProductFamilies(String ifMatch, ProductFamilyListInputDto body) {
		List<FamilyInput> input = body.getItems()
			.stream()
			.map(item -> new FamilyInput(item.getId(), item.getName()))
			.toList();
		return familyList(families.replace(input, ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_READ)
	public ResponseEntity<PriceListSummaryListDto> listPriceLists() {
		return ResponseEntity.ok(new PriceListSummaryListDto(lists.list().stream().map(list -> {
			var dto = new PriceListSummaryDto(list.getId(), list.getName(), (int) list.getRuleCount(),
					(int) list.getCustomerCount());
			dto.setDiscount(rate(new Percentage(list.getDiscount())));
			return dto;
		}).toList()));
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_EDIT)
	public ResponseEntity<PriceListDto> createPriceList(PriceListInputDto body, UUID idempotencyKey) {
		PriceListView view = lists.create(toInput(body));
		return ResponseEntity.created(URI.create("/api/v1/price-lists/" + view.list().id()))
			.eTag(ETags.of(view.list().version()))
			.body(toDto(view));
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_READ)
	public ResponseEntity<PriceListDto> getPriceList(UUID priceListId) {
		return respond(lists.get(priceListId));
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_EDIT)
	public ResponseEntity<PriceListDto> updatePriceList(String ifMatch, UUID priceListId, PriceListInputDto body) {
		return respond(lists.update(priceListId, toInput(body), ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_EDIT)
	public ResponseEntity<Void> deletePriceList(UUID priceListId) {
		lists.delete(priceListId);
		return ResponseEntity.noContent().build();
	}

	@Override
	@RequiresPermission(Permission.PRODUCT_READ)
	public ResponseEntity<ProductPriceDto> getProductPrice(UUID productId, UUID customerId) {
		ProductPrice price = lists.priceFor(productId, customerId);
		var dto = new ProductPriceDto(Documents.price(price.price().unitPrice()));
		dto.setDiscount(rate(price.price().discount()));
		dto.setPriceListId(price.listId());
		dto.setPriceListName(price.listName());
		return ResponseEntity.ok(dto);
	}

	private ResponseEntity<ProductFamilyListDto> familyList(List<ProductFamily> list) {
		Map<UUID, Long> counts = families.productCounts();
		return ResponseEntity.ok()
			.eTag(ETags.of(ProductFamilyService.versionOf(list)))
			.body(new ProductFamilyListDto(list.stream()
				.map(family -> new ProductFamilyDto(family.id(), family.name(),
						counts.getOrDefault(family.id(), 0L).intValue()))
				.toList()));
	}

	private static ResponseEntity<PriceListDto> respond(PriceListView view) {
		return ResponseEntity.ok().eTag(ETags.of(view.list().version())).body(toDto(view));
	}

	private static PriceListInput toInput(PriceListInputDto body) {
		return new PriceListInput(body.getName(), decimal(body.getDiscount()), body.getRules()
			.stream()
			.map(rule -> new RuleInput(rule.getProductId(), rule.getFamilyId(),
					Documents.euros("rules.unitPrice", rule.getUnitPrice()), decimal(rule.getDiscount())))
			.toList(), body.getCustomerIds());
	}

	private static PriceListDto toDto(PriceListView view) {
		PriceList list = view.list();
		var dto = new PriceListDto(list.id(), list.name(), list.rules().stream().map(PriceListsController::toDto).toList(),
				view.customers().stream().map(entry -> new PartyRefDto(entry.getKey(), entry.getValue())).toList(),
				list.createdAt().atOffset(ZoneOffset.UTC), list.updatedAt().atOffset(ZoneOffset.UTC));
		dto.setDiscount(rate(list.discount()));
		return dto;
	}

	private static PriceListRuleDto toDto(Rule rule) {
		var dto = new PriceListRuleDto();
		dto.setProductId(rule.productId());
		dto.setFamilyId(rule.familyId());
		dto.setUnitPrice(rule.unitPrice() == null ? null : Documents.price(rule.unitPrice()));
		dto.setDiscount(rule.discount() == null ? null : rule.discount().toPlainString());
		return dto;
	}

	private static BigDecimal decimal(String value) {
		return value == null ? null : new BigDecimal(value);
	}

	/** Sin descuento, nada. */
	private static String rate(Percentage discount) {
		return discount.isZero() ? null : discount.toPlainString();
	}

}
