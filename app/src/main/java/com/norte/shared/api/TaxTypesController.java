package com.norte.shared.api;

import java.net.URI;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.norte.contract.api.TaxesApi;
import com.norte.contract.model.TaxKindDto;
import com.norte.contract.model.TaxRatePeriodDto;
import com.norte.contract.model.TaxTypeDto;
import com.norte.contract.model.TaxTypeInputDto;
import com.norte.contract.model.TaxTypeListDto;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.application.tax.TaxTypeService;
import com.norte.shared.application.tax.TaxTypeService.RateInput;
import com.norte.shared.application.tax.TaxTypeService.TaxTypeInput;
import com.norte.shared.application.tax.TaxTypeService.TaxTypeView;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.tax.TaxRatePeriod.Rate;
import com.norte.shared.domain.tax.TaxType;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Tipos impositivos con sus tramos de vigencia, en Ajustes (paso 1.12). */
@RestController
class TaxTypesController implements TaxesApi {

	private static final String PATH = "/api/v1/settings/tax-types/";

	private final TaxTypeService taxTypes;

	TaxTypesController(TaxTypeService taxTypes) {
		this.taxTypes = taxTypes;
	}

	@Override
	@RequiresPermission(Permission.SETTINGS_READ)
	public ResponseEntity<TaxTypeListDto> listTaxTypes() {
		return ResponseEntity.ok(new TaxTypeListDto(taxTypes.list().stream().map(TaxTypesController::toDto).toList()));
	}

	@Override
	@RequiresPermission(Permission.SETTINGS_EDIT)
	public ResponseEntity<TaxTypeDto> createTaxType(TaxTypeInputDto body, UUID idempotencyKey) {
		TaxTypeView created = taxTypes.create(toInput(body));
		return ResponseEntity.created(URI.create(PATH + created.type().id()))
			.eTag(ETags.of(created.type().version()))
			.body(toDto(created));
	}

	@Override
	@RequiresPermission(Permission.SETTINGS_READ)
	public ResponseEntity<TaxTypeDto> getTaxType(UUID taxTypeId) {
		return response(taxTypes.get(taxTypeId));
	}

	@Override
	@RequiresPermission(Permission.SETTINGS_EDIT)
	public ResponseEntity<TaxTypeDto> updateTaxType(String ifMatch, UUID taxTypeId, TaxTypeInputDto body) {
		return response(taxTypes.update(taxTypeId, toInput(body), ETags.parse(ifMatch)));
	}

	private static ResponseEntity<TaxTypeDto> response(TaxTypeView view) {
		return ResponseEntity.ok().eTag(ETags.of(view.type().version())).body(toDto(view));
	}

	private static TaxTypeInput toInput(TaxTypeInputDto body) {
		List<RateInput> rates = body.getRates() == null ? List.of()
				: body.getRates()
					.stream()
					.map(rate -> new RateInput(rate.getValidFrom(), rate.getRate(), rate.getEquivalenceSurcharge()))
					.toList();
		return new TaxTypeInput(body.getKind() == null ? null : body.getKind().getValue(), body.getName(),
				body.getIsDefault(), rates);
	}

	static TaxTypeDto toDto(TaxTypeView view) {
		TaxType type = view.type();
		var dto = new TaxTypeDto(TaxKindDto.fromValue(type.kind().code()), type.name(),
				view.rates().stream().map(TaxTypesController::toDto).toList(), type.id(),
				view.current().map(TaxTypesController::toDto).orElse(null), type.createdAt().atOffset(ZoneOffset.UTC),
				type.updatedAt().atOffset(ZoneOffset.UTC));
		dto.setIsDefault(type.isDefault());
		return dto;
	}

	private static TaxRatePeriodDto toDto(Rate rate) {
		var dto = new TaxRatePeriodDto(rate.validFrom(), rate.rate().toPlainString());
		dto.setEquivalenceSurcharge(rate.equivalenceSurcharge().map(Percentage::toPlainString).orElse(null));
		return dto;
	}

}
