package com.norte.accounting.api;

import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.UUID;

import com.norte.accounting.application.AccountService;
import com.norte.accounting.application.Ledger;
import com.norte.accounting.application.LedgerService;
import com.norte.accounting.domain.Account;
import com.norte.contract.api.AccountsApi;
import com.norte.contract.model.AccountDto;
import com.norte.contract.model.AccountInputDto;
import com.norte.contract.model.AccountLedgerDto;
import com.norte.contract.model.AccountLedgerRowDto;
import com.norte.contract.model.AccountListDto;
import com.norte.contract.model.AccountNatureDto;
import com.norte.contract.model.AccountRefDto;
import com.norte.contract.model.AccountUpdateInputDto;
import com.norte.shared.api.Documents;
import com.norte.shared.api.ETags;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.access.Permission;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Plan contable y libro mayor (pasos 5.1 y 5.3). */
@RestController
class AccountsController implements AccountsApi {

	private final AccountService accounts;

	private final LedgerService ledger;

	AccountsController(AccountService accounts, LedgerService ledger) {
		this.accounts = accounts;
		this.ledger = ledger;
	}

	static AccountRefDto ref(Account account) {
		return new AccountRefDto(account.id(), account.code(), account.name());
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_READ)
	public ResponseEntity<AccountListDto> listAccounts() {
		return ResponseEntity.ok(new AccountListDto(accounts.list().stream().map(AccountsController::toDto).toList()));
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_EDIT)
	public ResponseEntity<AccountDto> createAccount(AccountInputDto body, UUID idempotencyKey) {
		Account account = accounts.create(body.getCode(), body.getName());
		return ResponseEntity.created(URI.create("/api/v1/accounts/" + account.id()))
			.eTag(ETags.of(account.version()))
			.body(toDto(account));
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_READ)
	public ResponseEntity<AccountDto> getAccount(UUID accountId) {
		return respond(accounts.get(accountId));
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_EDIT)
	public ResponseEntity<AccountDto> updateAccount(String ifMatch, UUID accountId, AccountUpdateInputDto body) {
		return respond(accounts.update(accountId, body.getName(), Boolean.TRUE.equals(body.getArchived()),
				ETags.parse(ifMatch)));
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_READ)
	public ResponseEntity<AccountLedgerDto> getAccountLedger(UUID accountId, LocalDate from, LocalDate to) {
		LedgerService.AccountLedger found = ledger.account(accountId, from, to);
		var rows = new ArrayList<AccountLedgerRowDto>();
		Money balance = found.sums().opening();
		for (Ledger.Row row : found.rows()) {
			balance = balance.plus(row.debit()).minus(row.credit());
			rows.add(new AccountLedgerRowDto(Documents.ref(row.entryId(), row.number()), row.date(), row.description(),
					Documents.money(row.debit()), Documents.money(row.credit()), Documents.money(balance)));
		}
		return ResponseEntity.ok(new AccountLedgerDto(ref(found.account()), found.range().from(), found.range().to(),
				Documents.money(found.sums().opening()), Documents.money(found.sums().debit()),
				Documents.money(found.sums().credit()), Documents.money(found.sums().balance()), rows));
	}

	private static ResponseEntity<AccountDto> respond(Account account) {
		return ResponseEntity.ok().eTag(ETags.of(account.version())).body(toDto(account));
	}

	private static AccountDto toDto(Account account) {
		return new AccountDto(account.id(), account.code(), account.name(),
				AccountNatureDto.fromValue(account.nature().code()), account.isAutomatic(), account.isArchived());
	}

}
