package com.norte.treasury.api;

import com.norte.contract.model.DirectDebitBatchStatusDto;
import com.norte.contract.model.DirectDebitBatchSummaryDto;
import com.norte.contract.model.DueDirectionDto;
import com.norte.contract.model.DueItemDto;
import com.norte.contract.model.PartyRefDto;
import com.norte.contract.model.PaymentMeansDto;
import com.norte.shared.api.Documents;
import com.norte.treasury.application.DueItemService.DueItemView;
import com.norte.treasury.domain.DirectDebitBatch;
import com.norte.treasury.domain.DirectDebitBatchItem;
import com.norte.treasury.domain.Direction;
import com.norte.treasury.domain.DueItem;

/** Lo que comparten los controladores de tesorería. */
final class TreasuryMapping {

	private TreasuryMapping() {
	}

	static DueDirectionDto direction(Direction direction) {
		return DueDirectionDto.fromValue(direction.code());
	}

	static DueItemDto dueItem(DueItemView view) {
		DueItem item = view.item();
		var dto = new DueItemDto(item.id(), direction(item.direction()),
				Documents.ref(item.sourceId(), item.documentNumber()), new PartyRefDto(item.partyId(), item.partyName()),
				item.dueDate(), Documents.money(item.amount()), Documents.money(item.outstanding()),
				PaymentMeansDto.fromValue(item.means()), view.overdue(), view.hasMandate());
		dto.setBatch(view.batch() == null ? null : Documents.ref(view.batch().getBatchId(), view.batch().getNumber()));
		return dto;
	}

	static DirectDebitBatchSummaryDto batch(DirectDebitBatch batch) {
		return new DirectDebitBatchSummaryDto(batch.id(), batch.number(),
				DirectDebitBatchStatusDto.fromValue(batch.status().code()), batch.chargeDate(),
				Documents.money(batch.total()), batch.items().size(),
				(int) batch.items().stream().filter(DirectDebitBatchItem::isReturned).count());
	}

}
