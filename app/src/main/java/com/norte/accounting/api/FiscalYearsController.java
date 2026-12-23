package com.norte.accounting.api;

import java.time.LocalDate;
import java.util.UUID;

import com.norte.accounting.application.LedgerService;
import com.norte.accounting.application.LedgerService.FiscalYears;
import com.norte.accounting.application.LedgerService.TrialBalance;
import com.norte.contract.api.FiscalYearsApi;
import com.norte.contract.model.AccountingLockInputDto;
import com.norte.contract.model.FiscalYearDto;
import com.norte.contract.model.FiscalYearListDto;
import com.norte.contract.model.TrialBalanceDto;
import com.norte.contract.model.TrialBalanceRowDto;
import com.norte.shared.api.Documents;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.domain.access.Permission;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Balance y cierres (pasos 5.3 y 5.4). */
@RestController
class FiscalYearsController implements FiscalYearsApi {

	private final LedgerService ledger;

	FiscalYearsController(LedgerService ledger) {
		this.ledger = ledger;
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_READ)
	public ResponseEntity<TrialBalanceDto> getTrialBalance(LocalDate from, LocalDate to) {
		TrialBalance balance = ledger.trialBalance(from, to);
		return ResponseEntity.ok(new TrialBalanceDto(balance.range().from(), balance.range().to(),
				balance.rows()
					.stream()
					.map(row -> new TrialBalanceRowDto(AccountsController.ref(row.account()),
							Documents.money(row.sums().opening()), Documents.money(row.sums().debit()),
							Documents.money(row.sums().credit()), Documents.money(row.sums().balance())))
					.toList(),
				Documents.money(balance.debit()), Documents.money(balance.credit()), Documents.money(balance.income()),
				Documents.money(balance.expenses()), Documents.money(balance.income().minus(balance.expenses()))));
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_READ)
	public ResponseEntity<FiscalYearListDto> listFiscalYears() {
		return respond(ledger.fiscalYears());
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_CLOSE)
	public ResponseEntity<FiscalYearListDto> closeFiscalYear(Integer fiscalYear, UUID idempotencyKey) {
		return respond(ledger.closeYear(fiscalYear));
	}

	@Override
	@RequiresPermission(Permission.ACCOUNTING_CLOSE)
	public ResponseEntity<FiscalYearListDto> setAccountingLock(AccountingLockInputDto body) {
		return respond(ledger.lockUntil(body.getLockedUntil()));
	}

	private static ResponseEntity<FiscalYearListDto> respond(FiscalYears years) {
		var dto = new FiscalYearListDto(years.years()
			.stream()
			.map(year -> new FiscalYearDto(year.year(), year.from(), year.to(), year.closed(),
					Documents.money(year.result()), year.entries()))
			.toList());
		dto.setLockedUntil(years.lockedUntil());
		return ResponseEntity.ok(dto);
	}

}
