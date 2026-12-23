package com.norte.treasury.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.norte.parties.Companies;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.documents.DocumentDelivery;
import com.norte.shared.application.documents.DocumentDelivery.Link;
import com.norte.shared.application.documents.DocumentLists;
import com.norte.shared.application.documents.DocumentNumbering;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Iban;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.treasury.domain.BankAccount;
import com.norte.treasury.domain.BankTransactionRepository;
import com.norte.treasury.domain.DirectDebitBatch;
import com.norte.treasury.domain.DirectDebitBatch.Charge;
import com.norte.treasury.domain.DirectDebitBatchItem;
import com.norte.treasury.domain.DirectDebitBatchRepository;
import com.norte.treasury.domain.DirectDebitBatchRepository.Reserved;
import com.norte.treasury.domain.Direction;
import com.norte.treasury.domain.DueItem;
import com.norte.treasury.domain.DueItemRepository;
import com.norte.treasury.domain.Mandate;
import com.norte.treasury.domain.MandateRepository;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Mandatos y remesas de recibos (paso 4.4). */
@Service
public class DirectDebitService {

	private final MandateRepository mandates;

	private final DirectDebitBatchRepository batches;

	private final DueItemRepository items;

	private final BankTransactionRepository transactions;

	private final BankAccountService accounts;

	private final DueItemSync sync;

	private final Companies companies;

	private final DocumentNumbering numbering;

	private final DocumentDelivery delivery;

	private final DirectDebitFile file;

	private final CompanySettingsService settings;

	private final Clock clock;

	DirectDebitService(MandateRepository mandates, DirectDebitBatchRepository batches, DueItemRepository items,
			BankTransactionRepository transactions, BankAccountService accounts, DueItemSync sync, Companies companies,
			DocumentNumbering numbering, DocumentDelivery delivery, DirectDebitFile file,
			CompanySettingsService settings, Clock clock) {
		this.mandates = mandates;
		this.batches = batches;
		this.items = items;
		this.transactions = transactions;
		this.accounts = accounts;
		this.sync = sync;
		this.companies = companies;
		this.numbering = numbering;
		this.delivery = delivery;
		this.file = file;
		this.settings = settings;
		this.clock = clock;
	}

	// --- Mandatos ---

	/** Por cliente, y de cada uno el activo primero. */
	@Transactional(readOnly = true)
	public List<MandateView> mandates(UUID companyId) {
		List<Mandate> found = mandates.findAll()
			.stream()
			.filter(mandate -> companyId == null || mandate.companyId().equals(companyId))
			.toList();
		Map<UUID, String> names = companies.names(found.stream().map(Mandate::companyId).collect(Collectors.toSet()));
		return found.stream()
			.map(mandate -> new MandateView(mandate, names.getOrDefault(mandate.companyId(), "")))
			.sorted(Comparator.comparing(MandateView::companyName, String.CASE_INSENSITIVE_ORDER)
				.thenComparing(view -> !view.mandate().isActive())
				.thenComparing(view -> view.mandate().createdAt(), Comparator.reverseOrder()))
			.toList();
	}

	@Transactional
	public MandateView createMandate(UUID companyId, String rawReference, String rawIban, LocalDate signedOn) {
		var check = new Violations();
		String reference = check.required("reference", rawReference, 35);
		if (reference != null && !reference.matches("[A-Za-z0-9/\\-?:().,'+ ]+")) {
			check.add("reference", "mandate.reference.invalid", "Solo letras sin tilde, cifras y / - ? : ( ) . , ' +");
		}
		else if (reference != null && mandates.existsByReference(reference)) {
			check.add("reference", "mandate.reference.duplicate", "Ya hay un mandato con esa referencia.");
		}
		Iban iban = BankAccountService.iban(check, "iban", rawIban);
		if (companyId == null || !companies.exists(companyId)) {
			check.add("companyId", "opportunity.company.invalid", "La empresa no existe.");
		}
		if (signedOn == null) {
			check.add("signedOn", "required", "Este campo es obligatorio.");
		}
		else if (signedOn.isAfter(settings.today())) {
			check.add("signedOn", "date.future", "No puede ser una fecha futura.");
		}
		check.throwIfAny();
		mandates.findByCompanyIdAndActiveTrue(companyId).ifPresent(Mandate::revoke);
		mandates.flush();
		Mandate mandate = mandates.saveAndFlush(
				new Mandate(TenantContext.requireTenantId(), companyId, reference, iban, signedOn, clock.instant()));
		return new MandateView(mandate, companies.names(List.of(companyId)).get(companyId));
	}

	@Transactional
	public MandateView revokeMandate(UUID id) {
		Mandate mandate = mandates.findById(id)
			.orElseThrow(() -> new NotFoundException("mandate.not_found", "No existe el mandato"));
		if (!mandate.isActive()) {
			throw new ConflictException("mandate.revoked", "El mandato ya está revocado");
		}
		mandate.revoke();
		return new MandateView(mandate, companies.names(List.of(mandate.companyId())).get(mandate.companyId()));
	}

	// --- Remesas ---

	@Transactional(readOnly = true)
	public Window<DirectDebitBatch> batches(int limit, ScrollPosition position) {
		Window<DirectDebitBatch> window = batches.findBy(Specification.<DirectDebitBatch>unrestricted(),
				q -> q.sortBy(DocumentLists.ORDER).limit(limit).scroll(position));
		window.forEach(DirectDebitBatch::items);
		return window;
	}

	@Transactional(readOnly = true)
	public BatchView batch(UUID id) {
		return view(batches.findById(id).orElseThrow(DirectDebitService::batchNotFound));
	}

	@Transactional
	public BatchView createBatch(UUID bankAccountId, LocalDate chargeDate, List<UUID> dueItemIds) {
		var check = new Violations();
		LocalDate today = settings.today();
		BankAccount account = bankAccountId == null ? null : accounts.find(bankAccountId);
		if (account == null || account.details().creditorId() == null) {
			check.add("bankAccountId", "batch.creditor_id.missing",
					"La cuenta necesita un identificador de acreedor para remesar.");
		}
		if (chargeDate == null) {
			check.add("chargeDate", "required", "Este campo es obligatorio.");
		}
		else if (chargeDate.isBefore(today)) {
			check.add("chargeDate", "batch.charge_date.past", "No puede ser una fecha pasada.");
		}
		Set<UUID> reserved = batches.reserved().stream().map(Reserved::getDueItemId).collect(Collectors.toSet());
		var charges = new ArrayList<Charge>();
		List<UUID> ids = dueItemIds == null ? List.of() : dueItemIds.stream().distinct().toList();
		if (ids.isEmpty()) {
			check.add("dueItemIds", "required", "Elige al menos un vencimiento.");
		}
		for (int i = 0; i < ids.size(); i++) {
			String field = "dueItemIds[" + i + "]";
			Optional<DueItem> item = items.findById(ids.get(i))
				.filter(found -> found.direction() == Direction.RECEIVABLE && found.outstanding().isPositive()
						&& !reserved.contains(found.id()));
			if (item.isEmpty()) {
				check.add(field, "batch.item.invalid", "No es un cobro pendiente o ya está en otra remesa.");
				continue;
			}
			Optional<Mandate> mandate = mandates.findByCompanyIdAndActiveTrue(item.get().partyId());
			if (mandate.isEmpty()) {
				check.add(field, "batch.item.no_mandate", item.get().partyName() + " no tiene un mandato activo.");
				continue;
			}
			charges.add(new Charge(item.get().id(), mandate.get().id(), item.get().outstanding()));
		}
		check.throwIfAny();
		return view(batches.saveAndFlush(DirectDebitBatch.create(TenantContext.requireTenantId(),
				numbering.next(DocumentNumbering.Prefix.RM, today), account.id(), today, chargeDate, charges,
				clock.instant())));
	}

	@Transactional
	public void deleteBatch(UUID id) {
		DirectDebitBatch batch = lock(id);
		requireOpen(batch);
		batches.delete(batch);
	}

	/** El XML para el banco, con los datos actuales de la empresa. */
	@Transactional(readOnly = true)
	public Link file(UUID id) {
		BatchView view = batch(id);
		DirectDebitBatch batch = view.batch();
		BankAccount.Details account = view.account().details();
		if (account.creditorId() == null) {
			throw new ConflictException("batch.creditor_id.missing",
					"La cuenta necesita un identificador de acreedor para remesar");
		}
		Map<UUID, Mandate> used = mandates
			.findAllById(batch.items().stream().map(DirectDebitBatchItem::mandateId).toList())
			.stream()
			.collect(Collectors.toMap(Mandate::id, Function.identity()));
		String creditor = settings.current().details().legalName();
		List<DirectDebitFile.Debit> debits = batch.items().stream().map(item -> {
			DueItem due = view.dueItems().get(item.dueItemId());
			Mandate mandate = used.get(item.mandateId());
			return new DirectDebitFile.Debit(batch.number() + "-" + due.documentNumber(), item.amount(),
					mandate.reference(), mandate.signedOn(), due.partyName(), mandate.iban(),
					"Factura " + due.documentNumber());
		}).toList();
		return delivery.link(batch.number() + ".xml",
				file.write(new DirectDebitFile.Batch(batch.number(), batch.createdAt(), batch.chargeDate(), creditor,
						account.creditorId(), account.iban(), account.bic(), debits)),
				"application/xml");
	}

	/** El banco la ha abonado: registra el cobro de cada recibo en la fecha de cargo. */
	@Transactional
	public BatchView settleBatch(UUID id) {
		DirectDebitBatch batch = lock(id);
		requireOpen(batch);
		return view(settle(batch, batch.chargeDate()));
	}

	DirectDebitBatch settle(DirectDebitBatch batch, LocalDate date) {
		var settlements = new HashMap<UUID, UUID>();
		for (DirectDebitBatchItem item : batch.items()) {
			DueItem due = items.findById(item.dueItemId()).orElseThrow();
			if (item.amount().isGreaterThan(due.outstanding())) {
				throw new ConflictException("batch.item.changed", "La factura " + due.documentNumber()
						+ " ya se ha cobrado por otro lado: borra la remesa y vuelve a hacerla");
			}
			// Un cobro no puede ser anterior a la factura, aunque la fecha de cargo lo sea.
			settlements.put(due.id(), sync.settle(due, date, item.amount(), null, "Remesa " + batch.number()));
		}
		batch.settle(settlements);
		return batches.saveAndFlush(batch);
	}

	/** Deshace el cobro de una remesa que se dio por cobrada al conciliar. */
	void reopen(UUID batchId) {
		DirectDebitBatch batch = lock(batchId);
		if (batch.items().stream().anyMatch(DirectDebitBatchItem::isReturned)) {
			throw new ConflictException("batch.returned", "La remesa tiene recibos devueltos");
		}
		for (DirectDebitBatchItem item : batch.items()) {
			DueItem due = items.findById(item.dueItemId()).orElseThrow();
			item.settlementId().ifPresent(settlement -> sync.unsettle(due.direction(), due.sourceId(), settlement));
		}
		batch.reopen();
		batches.saveAndFlush(batch);
	}

	/** El banco ha devuelto un recibo: su factura vuelve a deberse. */
	@Transactional
	public BatchView returnItem(UUID batchId, UUID dueItemId) {
		DirectDebitBatch batch = lock(batchId);
		DirectDebitBatchItem item = batch.items()
			.stream()
			.filter(candidate -> candidate.dueItemId().equals(dueItemId))
			.findFirst()
			.orElseThrow(() -> new NotFoundException("due_item.not_found", "El recibo no es de esta remesa"));
		if (!batch.isSettled() || item.isReturned()) {
			throw new ConflictException("batch.item.not_collected", "Solo se devuelve un recibo cobrado");
		}
		DueItem due = items.findById(dueItemId).orElseThrow();
		sync.unsettle(due.direction(), due.sourceId(), item.giveBack());
		return view(batches.saveAndFlush(batch));
	}

	DirectDebitBatch lock(UUID id) {
		return batches.findForUpdate(id).orElseThrow(DirectDebitService::batchNotFound);
	}

	private void requireOpen(DirectDebitBatch batch) {
		if (batch.isSettled()) {
			throw new ConflictException("batch.settled", "La remesa ya está cobrada");
		}
	}

	private static NotFoundException batchNotFound() {
		return new NotFoundException("batch.not_found", "No existe la remesa");
	}

	private BatchView view(DirectDebitBatch batch) {
		return new BatchView(batch, accounts.find(batch.bankAccountId()),
				items.findAllById(batch.items().stream().map(DirectDebitBatchItem::dueItemId).toList())
					.stream()
					.collect(Collectors.toMap(DueItem::id, Function.identity())));
	}

	public record MandateView(Mandate mandate, String companyName) {
	}

	public record BatchView(DirectDebitBatch batch, BankAccount account, Map<UUID, DueItem> dueItems) {
	}

}
