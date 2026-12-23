package com.norte.treasury.api;

import java.net.URI;
import java.time.ZoneOffset;
import java.util.UUID;

import com.norte.contract.api.BankAccountsApi;
import com.norte.contract.model.BankAccountDto;
import com.norte.contract.model.BankAccountInputDto;
import com.norte.contract.model.BankAccountListDto;
import com.norte.contract.model.BankStatementInputDto;
import com.norte.contract.model.BankStatementResultDto;
import com.norte.contract.model.BankTransactionDetailDto;
import com.norte.contract.model.BankTransactionDto;
import com.norte.contract.model.BankTransactionMatchDto;
import com.norte.contract.model.BankTransactionPageDto;
import com.norte.contract.model.BankTransactionStatusDto;
import com.norte.contract.model.DismissalInputDto;
import com.norte.contract.model.ReconciliationInputDto;
import com.norte.shared.api.DateCursor;
import com.norte.shared.api.Documents;
import com.norte.shared.api.ETags;
import com.norte.shared.api.problem.InvalidParameterException;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.access.Permission;
import com.norte.treasury.application.BankAccountService;
import com.norte.treasury.application.BankAccountService.AccountInput;
import com.norte.treasury.application.BankAccountService.AccountView;
import com.norte.treasury.application.BankAccountService.ImportResult;
import com.norte.treasury.application.ReconciliationService;
import com.norte.treasury.application.ReconciliationService.TransactionView;
import com.norte.treasury.domain.BankAccount;
import com.norte.treasury.domain.BankTransaction;

import org.springframework.data.domain.Window;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Cuentas bancarias, extractos y conciliación (pasos 4.4 y 4.5). */
@RestController
class BankAccountsController implements BankAccountsApi {

	private static final DateCursor CURSOR = new DateCursor("issueDate");

	private final BankAccountService accounts;

	private final ReconciliationService reconciliation;

	BankAccountsController(BankAccountService accounts, ReconciliationService reconciliation) {
		this.accounts = accounts;
		this.reconciliation = reconciliation;
	}

	@Override
	@RequiresPermission(Permission.TREASURY_READ)
	public ResponseEntity<BankAccountListDto> listBankAccounts() {
		return ResponseEntity
			.ok(new BankAccountListDto(accounts.list().stream().map(BankAccountsController::toDto).toList()));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<BankAccountDto> createBankAccount(BankAccountInputDto body, UUID idempotencyKey) {
		AccountView view = accounts.create(toInput(body));
		return ResponseEntity.created(URI.create("/api/v1/bank-accounts/" + view.account().id()))
			.eTag(ETags.of(view.account().version()))
			.body(toDto(view));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_READ)
	public ResponseEntity<BankAccountDto> getBankAccount(UUID bankAccountId) {
		return respond(accounts.get(bankAccountId));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<BankAccountDto> updateBankAccount(String ifMatch, UUID bankAccountId,
			BankAccountInputDto body) {
		return respond(accounts.update(bankAccountId, toInput(body), ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<BankStatementResultDto> importBankStatement(UUID bankAccountId, BankStatementInputDto body,
			UUID idempotencyKey) {
		ImportResult result = accounts.importStatement(bankAccountId, body.getContent());
		return ResponseEntity.ok(new BankStatementResultDto(result.imported(), result.skipped()));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_READ)
	public ResponseEntity<BankTransactionPageDto> listBankTransactions(UUID bankAccountId, String cursor, Integer limit,
			String status) {
		BankTransaction.Status only = switch (status == null ? "all" : status) {
			case "all" -> null;
			case "pending" -> BankTransaction.Status.PENDING;
			case "reconciled" -> BankTransaction.Status.RECONCILED;
			case "dismissed" -> BankTransaction.Status.DISMISSED;
			default -> throw new InvalidParameterException("Filtro no admitido: " + status);
		};
		Window<BankTransaction> window = reconciliation.list(bankAccountId, only, limit == null ? 25 : limit,
				CURSOR.decode(cursor));
		return ResponseEntity.ok(new BankTransactionPageDto(
				window.stream().map(BankAccountsController::toDto).toList(), CURSOR.pageInfo(window)));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_READ)
	public ResponseEntity<BankTransactionDetailDto> getBankTransaction(UUID bankTransactionId) {
		return respond(reconciliation.get(bankTransactionId));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<BankTransactionDetailDto> reconcileBankTransaction(UUID bankTransactionId,
			ReconciliationInputDto body, UUID idempotencyKey) {
		return respond(reconciliation.reconcile(bankTransactionId, body.getDueItemIds(), body.getBatchId()));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<BankTransactionDetailDto> dismissBankTransaction(UUID bankTransactionId,
			DismissalInputDto body) {
		return respond(reconciliation.dismiss(bankTransactionId, body.getNote()));
	}

	@Override
	@RequiresPermission(Permission.TREASURY_EDIT)
	public ResponseEntity<BankTransactionDetailDto> undoBankTransaction(UUID bankTransactionId) {
		return respond(reconciliation.undo(bankTransactionId));
	}

	private static ResponseEntity<BankAccountDto> respond(AccountView view) {
		return ResponseEntity.ok().eTag(ETags.of(view.account().version())).body(toDto(view));
	}

	private static ResponseEntity<BankTransactionDetailDto> respond(TransactionView view) {
		BankTransaction transaction = view.transaction();
		return ResponseEntity.ok(new BankTransactionDetailDto(toDto(transaction), transaction.bankAccountId(),
				transaction.matches().stream().map(match -> {
					var dto = new BankTransactionMatchDto(TreasuryMapping.direction(match.direction()),
							Documents.money(match.amount()));
					if (match.batchId() != null) {
						dto.setBatch(Documents.ref(match.batchId(), match.number()));
					}
					else {
						dto.setInvoice(Documents.ref(match.sourceId(), match.number()));
					}
					return dto;
				}).toList(), view.dueItems().stream().map(TreasuryMapping::dueItem).toList(),
				view.batches().stream().map(TreasuryMapping::batch).toList()));
	}

	private static AccountInput toInput(BankAccountInputDto body) {
		return new AccountInput(body.getName(), body.getIban(), body.getBic(), body.getCreditorId(),
				Documents.euros("openingBalance", body.getOpeningBalance()), body.getOpeningDate(),
				Boolean.TRUE.equals(body.getArchived()));
	}

	private static BankAccountDto toDto(AccountView view) {
		BankAccount account = view.account();
		BankAccount.Details details = account.details();
		var dto = new BankAccountDto(account.id(), details.name(), details.iban().value(),
				Documents.money(details.openingBalance()), details.openingDate(), details.archived(),
				Documents.money(view.balance()), view.pending(), account.createdAt().atOffset(ZoneOffset.UTC),
				account.updatedAt().atOffset(ZoneOffset.UTC));
		dto.setBic(details.bic());
		dto.setCreditorId(details.creditorId() == null ? null : details.creditorId().value());
		return dto;
	}

	private static BankTransactionDto toDto(BankTransaction transaction) {
		var dto = new BankTransactionDto(transaction.id(), transaction.operationDate(), transaction.valueDate(),
				Documents.money(transaction.amount()), transaction.concept(),
				BankTransactionStatusDto.fromValue(transaction.status().code()));
		dto.setNote(transaction.note().orElse(null));
		return dto;
	}

}
