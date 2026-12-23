package com.norte.treasury.api;

import java.net.URI;
import java.time.ZoneOffset;
import java.util.UUID;

import com.norte.contract.api.DirectDebitsApi;
import com.norte.contract.model.DirectDebitBatchDto;
import com.norte.contract.model.DirectDebitBatchInputDto;
import com.norte.contract.model.DirectDebitBatchItemDto;
import com.norte.contract.model.DirectDebitBatchPageDto;
import com.norte.contract.model.DirectDebitBatchStatusDto;
import com.norte.contract.model.DirectDebitMandateDto;
import com.norte.contract.model.DirectDebitMandateInputDto;
import com.norte.contract.model.DirectDebitMandateListDto;
import com.norte.contract.model.DownloadLinkDto;
import com.norte.contract.model.PartyRefDto;
import com.norte.shared.api.DateCursor;
import com.norte.shared.api.Documents;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.application.documents.DocumentDelivery.Link;
import com.norte.shared.domain.access.Permission;
import com.norte.treasury.application.DirectDebitService;
import com.norte.treasury.application.DirectDebitService.BatchView;
import com.norte.treasury.application.DirectDebitService.MandateView;
import com.norte.treasury.domain.DirectDebitBatch;
import com.norte.treasury.domain.DueItem;
import com.norte.treasury.domain.Mandate;

import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Mandatos y remesas de recibos (paso 4.4). */
@RestController
class DirectDebitsController implements DirectDebitsApi {

	private static final DateCursor CURSOR = new DateCursor("issueDate");

	private final DirectDebitService service;

	DirectDebitsController(DirectDebitService service) {
		this.service = service;
	}

	@Override
	@RequiresPermission(Permission.TREASURY_READ)
	public ResponseEntity<DirectDebitMandateListDto> listDirectDebitMandates(UUID companyId) {
		return ResponseEntity.ok(new DirectDebitMandateListDto(
				service.mandates(companyId).stream().map(DirectDebitsController::toDto).toList()));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<DirectDebitMandateDto> createDirectDebitMandate(DirectDebitMandateInputDto body,
			UUID idempotencyKey) {
		MandateView view = service.createMandate(body.getCompanyId(), body.getReference(), body.getIban(),
				body.getSignedOn());
		return ResponseEntity.created(URI.create("/api/v1/direct-debit-mandates?companyId=" + body.getCompanyId()))
			.body(toDto(view));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<DirectDebitMandateDto> revokeDirectDebitMandate(UUID mandateId) {
		return ResponseEntity.ok(toDto(service.revokeMandate(mandateId)));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_READ)
	public ResponseEntity<DirectDebitBatchPageDto> listDirectDebitBatches(String cursor, Integer limit) {
		Window<DirectDebitBatch> window = service.batches(limit == null ? 25 : limit, CURSOR.decode(cursor));
		return ResponseEntity.ok(new DirectDebitBatchPageDto(window.stream().map(TreasuryMapping::batch).toList(),
				CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<DirectDebitBatchDto> createDirectDebitBatch(DirectDebitBatchInputDto body,
			UUID idempotencyKey) {
		BatchView view = service.createBatch(body.getBankAccountId(), body.getChargeDate(), body.getDueItemIds());
		return ResponseEntity.created(URI.create("/api/v1/direct-debit-batches/" + view.batch().id())).body(toDto(view));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_READ)
	public ResponseEntity<DirectDebitBatchDto> getDirectDebitBatch(UUID batchId) {
		return ResponseEntity.ok(toDto(service.batch(batchId)));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<Void> deleteDirectDebitBatch(UUID batchId) {
		service.deleteBatch(batchId);
		return ResponseEntity.noContent().build();
	}

	@Override
	@RequiresPermission(Permission.TREASURY_READ)
	public ResponseEntity<DownloadLinkDto> getDirectDebitFile(UUID batchId) {
		Link link = service.file(batchId);
		return ResponseEntity.ok(new DownloadLinkDto(link.url(), link.expiresAt().atOffset(ZoneOffset.UTC)));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<DirectDebitBatchDto> settleDirectDebitBatch(UUID batchId, UUID idempotencyKey) {
		return ResponseEntity.ok(toDto(service.settleBatch(batchId)));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<DirectDebitBatchDto> returnDirectDebit(UUID batchId, UUID dueItemId) {
		return ResponseEntity.ok(toDto(service.returnItem(batchId, dueItemId)));
	}

	private static DirectDebitMandateDto toDto(MandateView view) {
		Mandate mandate = view.mandate();
		return new DirectDebitMandateDto(mandate.id(), new PartyRefDto(mandate.companyId(), view.companyName()),
				mandate.reference(), mandate.iban().value(), mandate.signedOn(), mandate.isActive(),
				mandate.createdAt().atOffset(ZoneOffset.UTC));
	}

	private static DirectDebitBatchDto toDto(BatchView view) {
		DirectDebitBatch batch = view.batch();
		return new DirectDebitBatchDto(batch.id(), batch.number(),
				DirectDebitBatchStatusDto.fromValue(batch.status().code()),
				new PartyRefDto(view.account().id(), view.account().details().name()), batch.chargeDate(),
				Documents.money(batch.total()), batch.items().stream().map(item -> {
					DueItem due = view.dueItems().get(item.dueItemId());
					return new DirectDebitBatchItemDto(item.dueItemId(),
							Documents.ref(due.sourceId(), due.documentNumber()),
							new PartyRefDto(due.partyId(), due.partyName()), Documents.money(item.amount()),
							item.isReturned());
				}).toList(), batch.createdAt().atOffset(ZoneOffset.UTC));
	}

}
