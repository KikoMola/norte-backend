package com.norte.treasury.application;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.norte.shared.application.documents.DocumentLists;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.ValidationException;
import com.norte.treasury.application.DueItemService.DueItemView;
import com.norte.treasury.domain.BankTransaction;
import com.norte.treasury.domain.BankTransaction.Match;
import com.norte.treasury.domain.BankTransaction.Status;
import com.norte.treasury.domain.BankTransactionRepository;
import com.norte.treasury.domain.DirectDebitBatch;
import com.norte.treasury.domain.DirectDebitBatchRepository;
import com.norte.treasury.domain.DirectDebitBatchRepository.Reserved;
import com.norte.treasury.domain.Direction;
import com.norte.treasury.domain.DueItem;
import com.norte.treasury.domain.DueItemRepository;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Conciliación (paso 4.5): casar cada movimiento del banco con lo que se cobra o se paga. */
@Service
public class ReconciliationService {

	static final int MAX_SUGGESTIONS = 5;

	private final BankTransactionRepository transactions;

	private final BankAccountService accounts;

	private final DueItemRepository items;

	private final DueItemService dueItems;

	private final DirectDebitBatchRepository batches;

	private final DirectDebitService directDebits;

	private final DueItemSync sync;

	ReconciliationService(BankTransactionRepository transactions, BankAccountService accounts, DueItemRepository items,
			DueItemService dueItems, DirectDebitBatchRepository batches, DirectDebitService directDebits,
			DueItemSync sync) {
		this.transactions = transactions;
		this.accounts = accounts;
		this.items = items;
		this.dueItems = dueItems;
		this.batches = batches;
		this.directDebits = directDebits;
		this.sync = sync;
	}

	@Transactional(readOnly = true)
	public Window<BankTransaction> list(UUID accountId, Status status, int limit, ScrollPosition position) {
		accounts.find(accountId);
		Specification<BankTransaction> spec = DocumentLists.<BankTransaction>with("bankAccountId", accountId)
			.and(DocumentLists.with("status", status == null ? null : status.code()));
		return transactions.findBy(spec, q -> q.sortBy(DocumentLists.ORDER).limit(limit).scroll(position));
	}

	@Transactional(readOnly = true)
	public TransactionView get(UUID id) {
		return view(transactions.findById(id).orElseThrow(ReconciliationService::notFound));
	}

	/**
	 * Concilia con vencimientos o con una remesa. Lo pendiente de lo elegido tiene que sumar el importe del movimiento;
	 * con un solo vencimiento, puede ser un cobro o un pago parcial.
	 */
	@Transactional
	public TransactionView reconcile(UUID id, List<UUID> dueItemIds, UUID batchId) {
		BankTransaction transaction = lockPending(id);
		boolean withItems = dueItemIds != null && !dueItemIds.isEmpty();
		if (withItems == (batchId != null)) {
			throw ValidationException.of("dueItemIds", "reconciliation.target", "Elige vencimientos o una remesa.");
		}
		transaction.reconcile(withItems ? settleItems(transaction, dueItemIds) : List.of(settleBatch(transaction, batchId)));
		return view(transactions.saveAndFlush(transaction));
	}

	private List<Match> settleItems(BankTransaction transaction, List<UUID> ids) {
		List<UUID> distinct = ids.stream().distinct().toList();
		Set<UUID> reserved = batches.reserved().stream().map(Reserved::getDueItemId).collect(Collectors.toSet());
		List<DueItem> chosen = distinct.stream()
			.map(id -> items.findById(id)
				.filter(item -> item.direction() == transaction.direction() && item.outstanding().isPositive()
						&& !reserved.contains(id))
				.orElseThrow(() -> ValidationException.of("dueItemIds", "reconciliation.item.invalid",
						"Algún vencimiento no existe, ya está saldado, es del otro sentido o está en una remesa.")))
			.toList();
		Money amount = transaction.amount().abs();
		Money outstanding = chosen.stream().map(DueItem::outstanding).reduce(Money.zero(Money.EUR), Money::plus);
		boolean partial = chosen.size() == 1 && outstanding.isGreaterThan(amount);
		if (!partial && outstanding.compareTo(amount) != 0) {
			throw ValidationException.of("dueItemIds", "reconciliation.amount.mismatch",
					"Lo pendiente de lo elegido no suma el importe del movimiento.");
		}
		var matches = new ArrayList<Match>();
		for (DueItem item : chosen) {
			Money part = partial ? amount : item.outstanding();
			UUID settlement = sync.settle(item, transaction.operationDate(), part, null, "Conciliado con el banco");
			matches.add(new Match(item.direction(), part, item.sourceId(), item.documentNumber(), settlement, null, false));
		}
		return matches;
	}

	private Match settleBatch(BankTransaction transaction, UUID batchId) {
		DirectDebitBatch batch = directDebits.lock(batchId);
		if (batch.total().compareTo(transaction.amount()) != 0) {
			throw ValidationException.of("batchId", "reconciliation.amount.mismatch",
					"El total de la remesa no es el importe del movimiento.");
		}
		if (transactions.existsForBatch(batchId)) {
			throw new ConflictException("batch.reconciled", "La remesa ya está conciliada con otro movimiento");
		}
		boolean open = !batch.isSettled();
		if (open) {
			directDebits.settle(batch, transaction.operationDate());
		}
		return new Match(Direction.RECEIVABLE, transaction.amount(), null, batch.number(), null, batchId, open);
	}

	@Transactional
	public TransactionView dismiss(UUID id, String rawNote) {
		BankTransaction transaction = lockPending(id);
		var check = new Violations();
		String note = check.optional("note", rawNote, 200);
		check.throwIfAny();
		transaction.dismiss(note);
		return view(transactions.saveAndFlush(transaction));
	}

	/** Vuelve a dejarlo pendiente y quita los cobros o pagos que se crearon al conciliarlo. */
	@Transactional
	public TransactionView undo(UUID id) {
		BankTransaction transaction = transactions.findForUpdate(id).orElseThrow(ReconciliationService::notFound);
		if (transaction.status() == Status.PENDING) {
			throw new ConflictException("bank_transaction.pending", "El movimiento no está conciliado");
		}
		for (Match match : transaction.undo()) {
			if (match.settledBatch()) {
				directDebits.reopen(match.batchId());
			}
			else if (match.sourceId() != null && stillThere(match)) {
				sync.unsettle(match.direction(), match.sourceId(), match.settlementId());
			}
		}
		return view(transactions.saveAndFlush(transaction));
	}

	/** El cobro se ha podido quitar ya desde la factura. */
	private boolean stillThere(Match match) {
		return sync.source(match.direction())
			.find(match.sourceId())
			.stream()
			.flatMap(invoice -> invoice.settlements().stream())
			.anyMatch(settlement -> settlement.id().equals(match.settlementId()));
	}

	private BankTransaction lockPending(UUID id) {
		BankTransaction transaction = transactions.findForUpdate(id).orElseThrow(ReconciliationService::notFound);
		if (transaction.status() != Status.PENDING) {
			throw new ConflictException("bank_transaction.not_pending", "El movimiento ya está conciliado o apartado");
		}
		return transaction;
	}

	private static NotFoundException notFound() {
		return new NotFoundException("bank_transaction.not_found", "No existe el movimiento");
	}

	private TransactionView view(BankTransaction transaction) {
		transaction.matches();
		if (transaction.status() != Status.PENDING) {
			return new TransactionView(transaction, List.of(), List.of());
		}
		List<DirectDebitBatch> sameTotal = batches.findOpen()
			.stream()
			.filter(batch -> batch.total().compareTo(transaction.amount()) == 0)
			.limit(MAX_SUGGESTIONS)
			.toList();
		return new TransactionView(transaction, dueItems.views(suggest(transaction)), sameTotal);
	}

	/**
	 * Vencimientos probables: por el número de la factura o el nombre de la empresa en el concepto, por el importe exacto
	 * y, a igualdad, por el vencimiento más cercano a la fecha del movimiento.
	 */
	private List<DueItem> suggest(BankTransaction transaction) {
		Set<UUID> reserved = batches.reserved().stream().map(Reserved::getDueItemId).collect(Collectors.toSet());
		var scored = new HashMap<DueItem, Integer>();
		for (DueItem item : items.findOpen(transaction.direction().code())) {
			int score = MatchScore.of(transaction.concept(), transaction.amount().abs(), item);
			if (score > 0 && !reserved.contains(item.id())) {
				scored.put(item, score);
			}
		}
		return scored.entrySet()
			.stream()
			.sorted(Map.Entry.<DueItem, Integer>comparingByValue()
				.reversed()
				.thenComparing(entry -> Math
					.abs(ChronoUnit.DAYS.between(entry.getKey().dueDate(), transaction.operationDate())))
				.thenComparing(entry -> entry.getKey().id()))
			.limit(MAX_SUGGESTIONS)
			.map(Map.Entry::getKey)
			.toList();
	}

	public record TransactionView(BankTransaction transaction, List<DueItemView> dueItems,
			List<DirectDebitBatch> batches) {
	}

}
