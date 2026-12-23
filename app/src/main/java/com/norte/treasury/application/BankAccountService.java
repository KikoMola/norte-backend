package com.norte.treasury.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.norte.shared.application.TenantContext;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Iban;
import com.norte.shared.domain.Iban.InvalidIbanException;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;
import com.norte.shared.domain.error.ValidationException;
import com.norte.treasury.domain.BankAccount;
import com.norte.treasury.domain.BankAccount.Details;
import com.norte.treasury.domain.BankAccountRepository;
import com.norte.treasury.domain.BankAccountRepository.Figures;
import com.norte.treasury.domain.BankTransaction;
import com.norte.treasury.domain.BankTransactionRepository;
import com.norte.treasury.domain.CreditorId;
import com.norte.treasury.domain.Norma43;
import com.norte.treasury.domain.Norma43.InvalidStatementException;
import com.norte.treasury.domain.Norma43.Movement;
import com.norte.treasury.domain.Norma43.Statement;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cuentas bancarias y sus extractos (pasos 4.4 y 4.5). */
@Service
public class BankAccountService {

	private static final UUID NO_ACCOUNT = new UUID(0, 0);

	private static final Pattern BIC = Pattern.compile("^[A-Z]{6}[A-Z0-9]{2}([A-Z0-9]{3})?$");

	private final BankAccountRepository accounts;

	private final BankTransactionRepository transactions;

	private final Clock clock;

	BankAccountService(BankAccountRepository accounts, BankTransactionRepository transactions, Clock clock) {
		this.accounts = accounts;
		this.transactions = transactions;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<AccountView> list() {
		Map<UUID, Figures> figures = accounts.figures()
			.stream()
			.collect(Collectors.toMap(Figures::getId, Function.identity()));
		return accounts.findAllOrdered().stream().map(account -> view(account, figures.get(account.id()))).toList();
	}

	/** Lo que hay entre todas las cuentas en uso. */
	@Transactional(readOnly = true)
	public Money totalBalance() {
		return list().stream()
			.filter(view -> !view.account().details().archived())
			.map(AccountView::balance)
			.reduce(Money.zero(Money.EUR), Money::plus);
	}

	@Transactional(readOnly = true)
	public AccountView get(UUID id) {
		find(id);
		return list().stream().filter(view -> view.account().id().equals(id)).findFirst().orElseThrow();
	}

	@Transactional
	public AccountView create(AccountInput input) {
		Details details = validate(input, NO_ACCOUNT);
		BankAccount account = accounts
			.saveAndFlush(BankAccount.create(TenantContext.requireTenantId(), details, clock.instant()));
		return get(account.id());
	}

	@Transactional
	public AccountView update(UUID id, AccountInput input, long expectedVersion) {
		BankAccount account = find(id);
		StaleVersionException.check(expectedVersion, account.version());
		account.update(validate(input, id), clock.instant());
		accounts.saveAndFlush(account);
		return get(id);
	}

	/** Importa un Norma 43. Los movimientos que ya estaban se reconocen por su huella y no se repiten. */
	@Transactional
	public ImportResult importStatement(UUID id, String content) {
		BankAccount account = find(id);
		List<Statement> statements;
		try {
			statements = Norma43.parse(content);
		}
		catch (InvalidStatementException ex) {
			throw ValidationException.of("content", "bank_statement.invalid",
					"El fichero no es un Norma 43 correcto: " + ex.getMessage() + ".");
		}
		List<Movement> movements = statements.stream()
			.filter(statement -> statement.belongsTo(account.details().iban()))
			.flatMap(statement -> statement.movements().stream())
			.toList();
		if (statements.stream().noneMatch(statement -> statement.belongsTo(account.details().iban()))) {
			throw ValidationException.of("content", "bank_statement.other_account", "El extracto es de otra cuenta.");
		}

		// Dos movimientos idénticos el mismo día son posibles: el segundo lleva «#2», y así los demás.
		var repeated = new HashMap<String, Integer>();
		var byFingerprint = new LinkedHashMap<String, Movement>();
		for (Movement movement : movements) {
			String hash = hash(movement);
			byFingerprint.put(hash + "#" + repeated.merge(hash, 1, Integer::sum), movement);
		}
		Set<String> known = byFingerprint.isEmpty() ? Set.of()
				: transactions.findKnown(id, byFingerprint.keySet());
		Instant now = clock.instant();
		List<BankTransaction> imported = byFingerprint.entrySet()
			.stream()
			.filter(entry -> !known.contains(entry.getKey()))
			.map(entry -> BankTransaction.imported(TenantContext.requireTenantId(), id, entry.getValue(),
					entry.getKey(), now))
			.toList();
		transactions.saveAllAndFlush(imported);
		return new ImportResult(imported.size(), known.size());
	}

	BankAccount find(UUID id) {
		return accounts.findById(id)
			.orElseThrow(() -> new NotFoundException("bank_account.not_found", "No existe la cuenta bancaria"));
	}

	private static AccountView view(BankAccount account, Figures figures) {
		Money opening = account.details().openingBalance();
		return figures == null ? new AccountView(account, opening, 0)
				: new AccountView(account, opening.plus(Money.of(figures.getMoved(), Money.EUR)),
						(int) figures.getPending());
	}

	private Details validate(AccountInput input, UUID id) {
		var check = new Violations();
		String name = check.required("name", input.name(), 100);
		Iban iban = iban(check, "iban", input.iban());
		if (iban != null && accounts.existsByIbanAndIdNot(iban.value(), id)) {
			check.add("iban", "bank_account.iban.duplicate", "Ya tienes una cuenta con ese IBAN.");
		}
		String bic = input.bic() == null || input.bic().isBlank() ? null
				: input.bic().replaceAll("\\s", "").toUpperCase(Locale.ROOT);
		if (bic != null && !BIC.matcher(bic).matches()) {
			check.add("bic", "bic.invalid", "El BIC tiene 8 u 11 caracteres.");
		}
		CreditorId creditorId = null;
		if (input.creditorId() != null && !input.creditorId().isBlank()) {
			try {
				creditorId = CreditorId.of(input.creditorId());
			}
			catch (IllegalArgumentException ex) {
				check.add("creditorId", "creditor_id.invalid", "El identificador de acreedor no es correcto.");
			}
		}
		if (input.openingBalance() == null || input.openingBalance().stripTrailingZeros().scale() > 2) {
			check.add("openingBalance", "amount.invalid", "El importe no es válido.");
		}
		if (input.openingDate() == null) {
			check.add("openingDate", "required", "Este campo es obligatorio.");
		}
		check.throwIfAny();
		return new Details(name, iban, bic, creditorId, Money.of(input.openingBalance(), Money.EUR),
				input.openingDate(), input.archived());
	}

	static Iban iban(Violations check, String field, String raw) {
		if (raw == null || raw.isBlank()) {
			check.add(field, "required", "Este campo es obligatorio.");
			return null;
		}
		try {
			return Iban.of(raw);
		}
		catch (InvalidIbanException ex) {
			check.add(field, "iban.invalid", "El IBAN no es correcto.");
			return null;
		}
	}

	private static String hash(Movement movement) {
		String text = String.join("|", movement.operationDate().toString(), movement.valueDate().toString(),
				movement.amount().toPlainString(), movement.concept(), movement.reference());
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is always available", ex);
		}
	}

	/** Una cuenta tal como llega, sin validar. */
	public record AccountInput(String name, String iban, String bic, String creditorId, BigDecimal openingBalance,
			LocalDate openingDate, boolean archived) {
	}

	public record AccountView(BankAccount account, Money balance, int pending) {
	}

	/** @param skipped los que ya estaban */
	public record ImportResult(int imported, int skipped) {
	}

}
