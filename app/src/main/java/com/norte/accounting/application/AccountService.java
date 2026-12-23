package com.norte.accounting.application;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.norte.accounting.domain.Account;
import com.norte.accounting.domain.AccountRepository;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Plan contable (paso 5.1). */
@Service
public class AccountService {

	private final AccountRepository accounts;

	private final Clock clock;

	AccountService(AccountRepository accounts, Clock clock) {
		this.accounts = accounts;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<Account> list() {
		return accounts.findAllByOrderByCode();
	}

	@Transactional(readOnly = true)
	public Map<UUID, Account> byId() {
		return list().stream().collect(Collectors.toMap(Account::id, Function.identity()));
	}

	@Transactional(readOnly = true)
	public Account get(UUID id) {
		return accounts.findById(id)
			.orElseThrow(() -> new NotFoundException("account.not_found", "No existe la cuenta contable"));
	}

	@Transactional
	public Account create(String code, String rawName) {
		var check = new Violations();
		String name = check.required("name", rawName, 150);
		if (!Account.isCode(code)) {
			check.add("code", "account.code.invalid", "El código tiene de 3 a 10 cifras y empieza por 1 a 7.");
		}
		else if (accounts.existsByCode(code)) {
			check.add("code", "account.code.duplicate", "Ya existe la cuenta " + code + ".");
		}
		check.throwIfAny();
		return accounts.saveAndFlush(new Account(TenantContext.requireTenantId(), code, name, clock.instant()));
	}

	@Transactional
	public Account update(UUID id, String rawName, boolean archived, long expectedVersion) {
		Account account = get(id);
		StaleVersionException.check(expectedVersion, account.version());
		var check = new Violations();
		String name = check.required("name", rawName, 150);
		if (archived && account.isAutomatic()) {
			check.add("archived", "account.automatic", "La usan los asientos automáticos.");
		}
		check.throwIfAny();
		account.update(name, archived, clock.instant());
		return accounts.saveAndFlush(account);
	}

}
