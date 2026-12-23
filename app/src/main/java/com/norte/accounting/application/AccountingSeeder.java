package com.norte.accounting.application;

import java.time.Clock;
import java.util.UUID;

import com.norte.accounting.domain.Account;
import com.norte.accounting.domain.AccountRepository;
import com.norte.accounting.domain.ChartOfAccounts;
import com.norte.shared.application.TenantSeeder;

import org.springframework.stereotype.Component;

/**
 * Plan contable en el alta de tenant (paso 5.1), y los asientos de las facturas que ya hubiera. Idempotente: no toca un
 * plan que ya existe, y lo ya contabilizado no se repite.
 */
@Component
class AccountingSeeder implements TenantSeeder {

	private final AccountRepository accounts;

	private final JournalSync sync;

	private final Clock clock;

	AccountingSeeder(AccountRepository accounts, JournalSync sync, Clock clock) {
		this.accounts = accounts;
		this.sync = sync;
		this.clock = clock;
	}

	@Override
	public void seed(UUID tenantId, String tenantName) {
		if (accounts.count() == 0) {
			accounts.saveAllAndFlush(ChartOfAccounts.INITIAL.entrySet()
				.stream()
				.map(entry -> new Account(tenantId, entry.getKey(), entry.getValue(), clock.instant()))
				.toList());
		}
		sync.syncAll();
	}

}
