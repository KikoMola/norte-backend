package com.norte.treasury.api;

import java.util.UUID;

import com.norte.contract.api.DueItemsApi;
import com.norte.contract.model.DueItemDto;
import com.norte.contract.model.DueItemPageDto;
import com.norte.contract.model.InvoicePaymentInputDto;
import com.norte.contract.model.TreasuryForecastDto;
import com.norte.contract.model.TreasuryForecastWeekDto;
import com.norte.shared.api.DateCursor;
import com.norte.shared.api.Documents;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.access.Permission;
import com.norte.treasury.application.DueItemService;
import com.norte.treasury.application.DueItemService.Filter;
import com.norte.treasury.application.DueItemService.Forecast;
import com.norte.treasury.domain.Direction;
import com.norte.treasury.domain.DueItem;

import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Vencimientos y previsión de caja (paso 4.3). */
@RestController
class DueItemsController implements DueItemsApi {

	private static final DateCursor CURSOR = new DateCursor("dueDate");

	private final DueItemService items;

	DueItemsController(DueItemService items) {
		this.items = items;
	}

	@Override
	@RequiresPermission(Permission.TREASURY_READ)
	public ResponseEntity<DueItemPageDto> listDueItems(String cursor, Integer limit, String q, String direction,
			String status) {
		Filter filter = Filter.fromParameter(status == null ? "open" : status)
			.orElseThrow(() -> new InvalidParameterException("Filtro no admitido: " + status));
		Direction only = switch (direction == null ? "all" : direction) {
			case "all" -> null;
			case "receivable" -> Direction.RECEIVABLE;
			case "payable" -> Direction.PAYABLE;
			default -> throw new InvalidParameterException("Sentido no admitido: " + direction);
		};
		Window<DueItem> window = items.list(only, filter, q, limit == null ? 25 : limit, CURSOR.decode(cursor));
		return ResponseEntity.ok(new DueItemPageDto(
				items.views(window.getContent()).stream().map(TreasuryMapping::dueItem).toList(),
				CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<DueItemDto> settleDueItem(UUID dueItemId, InvoicePaymentInputDto body, UUID idempotencyKey) {
		return ResponseEntity.ok(TreasuryMapping.dueItem(items.settle(dueItemId, body.getPaidOn(),
				Documents.euros("amount", body.getAmount()), body.getPaymentMethodId(), body.getNote())));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_READ)
	public ResponseEntity<TreasuryForecastDto> getTreasuryForecast(Integer weeks) {
		Forecast forecast = items.forecast(weeks == null ? 8 : weeks);
		return ResponseEntity.ok(new TreasuryForecastDto(Documents.money(forecast.balance()),
				Documents.money(forecast.overdueReceivable()), Documents.money(forecast.overduePayable()),
				forecast.weeks()
					.stream()
					.map(week -> new TreasuryForecastWeekDto(week.from(), week.to(), Documents.money(week.receivable()),
							Documents.money(week.payable()), Documents.money(week.balance())))
					.toList()));
	}

}
