package com.norte.sales.api;

import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.norte.contract.api.DeliveryNotesApi;
import com.norte.contract.model.DeliveryNoteDto;
import com.norte.contract.model.DeliveryNoteLineDto;
import com.norte.contract.model.DeliveryNotePageDto;
import com.norte.contract.model.DeliveryNoteStatusDto;
import com.norte.contract.model.DeliveryNoteSummaryDto;
import com.norte.contract.model.DownloadLinkDto;
import com.norte.contract.model.PartyRefDto;
import com.norte.contract.model.ProductUnitDto;
import com.norte.sales.application.DeliveryNoteService;
import com.norte.sales.domain.DeliveryNote;
import com.norte.shared.api.DateCursor;
import com.norte.shared.api.Documents;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.application.documents.DocumentDelivery.Link;
import com.norte.shared.domain.access.Permission;

import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Albaranes (paso 3.5). */
@RestController
class DeliveryNotesController implements DeliveryNotesApi {

	private static final DateCursor CURSOR = new DateCursor("issueDate");

	private final DeliveryNoteService notes;

	DeliveryNotesController(DeliveryNoteService notes) {
		this.notes = notes;
	}

	@Override
	@RequiresPermission(Permission.SALES_ORDER_READ)
	public ResponseEntity<DeliveryNotePageDto> listDeliveryNotes(String cursor, Integer limit, String q) {
		Window<DeliveryNote> window = notes.list(q, limit == null ? 25 : limit, CURSOR.decode(cursor));
		Map<UUID, String> numbers = notes.orderNumbers(window.getContent());
		return ResponseEntity.ok(new DeliveryNotePageDto(
				window.stream().map(note -> summary(note, numbers)).toList(), CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.SALES_ORDER_READ)
	public ResponseEntity<DeliveryNoteDto> getDeliveryNote(UUID deliveryNoteId) {
		return respond(notes.get(deliveryNoteId));
	}

	@Override
	@RequiresPermission(Permission.SALES_ORDER_READ)
	public ResponseEntity<DownloadLinkDto> getDeliveryNotePdf(UUID deliveryNoteId) {
		Link link = notes.pdf(deliveryNoteId);
		return ResponseEntity.ok(new DownloadLinkDto(link.url(), link.expiresAt().atOffset(ZoneOffset.UTC)));
	}

	@Override
	@RequiresPermission(Permission.SALES_ORDER_EDIT)
	public ResponseEntity<DeliveryNoteDto> voidDeliveryNote(UUID deliveryNoteId) {
		return respond(notes.voidNote(deliveryNoteId));
	}

	private ResponseEntity<DeliveryNoteDto> respond(DeliveryNote note) {
		return ResponseEntity.ok(toDto(note, notes.orderNumbers(List.of(note))));
	}

	static DeliveryNoteSummaryDto summary(DeliveryNote note, Map<UUID, String> orderNumbers) {
		return new DeliveryNoteSummaryDto(note.id(), note.number(), status(note),
				new PartyRefDto(note.partyId(), note.partyName()),
				Documents.ref(note.orderId(), orderNumbers.get(note.orderId())), note.issueDate());
	}

	static DeliveryNoteDto toDto(DeliveryNote note, Map<UUID, String> orderNumbers) {
		DeliveryNote.Address address = note.address();
		var dto = new DeliveryNoteDto(note.id(), note.number(), status(note),
				new PartyRefDto(note.partyId(), note.partyName()),
				Documents.address(address.line1(), address.line2(), address.postalCode(), address.city(),
						address.province(), address.country()),
				Documents.ref(note.orderId(), orderNumbers.get(note.orderId())), note.issueDate(),
				note.lines().stream().map(line -> {
					var item = new DeliveryNoteLineDto(line.description(), Documents.quantity(line.quantity()),
							ProductUnitDto.fromValue(line.unit()));
					item.setProductId(line.productId().orElse(null));
					return item;
				}).toList(), note.createdAt().atOffset(ZoneOffset.UTC));
		dto.setNotes(note.notes().orElse(null));
		return dto;
	}

	private static DeliveryNoteStatusDto status(DeliveryNote note) {
		return note.isVoided() ? DeliveryNoteStatusDto.VOIDED : DeliveryNoteStatusDto.DELIVERED;
	}

}
