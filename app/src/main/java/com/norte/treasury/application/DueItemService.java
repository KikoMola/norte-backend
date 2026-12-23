package com.norte.treasury.application;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.norte.shared.application.documents.DocumentLists;
import com.norte.shared.application.settings.CompanySettingsService;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.error.ConflictException;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.ValidationException;
import com.norte.treasury.domain.DirectDebitBatchRepository;
import com.norte.treasury.domain.DirectDebitBatchRepository.Reserved;
import com.norte.treasury.domain.Direction;
import com.norte.treasury.domain.DueItem;
import com.norte.treasury.domain.DueItemRepository;
import com.norte.treasury.domain.Mandate;
import com.norte.treasury.domain.MandateRepository;

import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Window;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Vencimientos y previsión de caja (paso 4.3). */
@Service
public class DueItemService {

	private static final Sort ORDER = Sort.by(Sort.Order.asc("dueDate"), Sort.Order.asc("createdAt"),
			Sort.Order.asc("id"));

	private final DueItemRepository items;

	private final MandateRepository mandates;

	private final DirectDebitBatchRepository batches;

	private final DueItemSync sync;

	private final BankAccountService accounts;

	private final CompanySettingsService settings;

	DueItemService(DueItemRepository items, MandateRepository mandates, DirectDebitBatchRepository batches,
			DueItemSync sync, BankAccountService accounts, CompanySettingsService settings) {
		this.items = items;
		this.mandates = mandates;
		this.batches = batches;
		this.sync = sync;
		this.accounts = accounts;
		this.settings = settings;
	}

	@Transactional(readOnly = true)
	public Window<DueItem> list(Direction direction, Filter filter, String query, int limit, ScrollPosition position) {
		Specification<DueItem> spec = filter.matching(settings.today())
			.and(DocumentLists.with("direction", direction == null ? null : direction.code()))
			.and(DocumentLists.containing(query, "documentNumber", "partyName"));
		return items.findBy(spec, q -> q.sortBy(ORDER).limit(limit).scroll(position));
	}

	/** Lo que se enseña de cada vencimiento además de sus datos: si está vencido, si se puede remesar y su remesa. */
	@Transactional(readOnly = true)
	public List<DueItemView> views(List<DueItem> list) {
		LocalDate today = settings.today();
		Set<UUID> withMandate = mandates.findByActiveTrue()
			.stream()
			.map(Mandate::companyId)
			.collect(Collectors.toSet());
		Map<UUID, Reserved> reserved = batches.reserved()
			.stream()
			.collect(Collectors.toMap(Reserved::getDueItemId, Function.identity(), (first, second) -> first));
		return list.stream()
			.map(item -> new DueItemView(item, item.isOverdue(today),
					item.direction() == Direction.RECEIVABLE && withMandate.contains(item.partyId()),
					reserved.get(item.id())))
			.toList();
	}

	@Transactional
	public DueItemView settle(UUID id, LocalDate paidOn, BigDecimal amount, UUID paymentMethodId, String note) {
		DueItem item = find(id);
		if (batches.reserved().stream().anyMatch(reserved -> reserved.getDueItemId().equals(id))) {
			throw new ConflictException("due_item.in_batch", "Está en una remesa sin cobrar");
		}
		Money money = amount == null || amount.stripTrailingZeros().scale() > 2 ? null : Money.of(amount, Money.EUR);
		if (money == null) {
			throw ValidationException.of("amount", "payment.amount.invalid",
					"Tiene que ser un importe mayor que cero, en céntimos.");
		}
		sync.settle(item, paidOn, money, paymentMethodId, note);
		return views(List.of(find(id))).getFirst();
	}

	/**
	 * Lo que se espera cobrar y pagar cada semana, a partir del saldo de hoy. Lo vencido sin cobrar no se cuenta (a saber
	 * cuándo llega); lo vencido sin pagar sí, en la primera semana.
	 */
	@Transactional(readOnly = true)
	public Forecast forecast(int weeks) {
		LocalDate today = settings.today();
		LocalDate sunday = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
		List<DueItem> open = items.findOpenUntil(sunday.plusWeeks(weeks - 1L));
		Money zero = Money.zero(Money.EUR);
		Money overdueReceivable = sum(open, Direction.RECEIVABLE, LocalDate.MIN, today.minusDays(1));
		Money overduePayable = sum(open, Direction.PAYABLE, LocalDate.MIN, today.minusDays(1));
		Money opening = accounts.totalBalance();
		Money balance = opening;
		var result = new ArrayList<Week>();
		for (int i = 0; i < weeks; i++) {
			LocalDate to = sunday.plusWeeks(i);
			LocalDate from = i == 0 ? today : to.minusDays(6);
			Money receivable = sum(open, Direction.RECEIVABLE, from, to);
			Money payable = sum(open, Direction.PAYABLE, from, to).plus(i == 0 ? overduePayable : zero);
			balance = balance.plus(receivable).minus(payable);
			result.add(new Week(from, to, receivable, payable, balance));
		}
		return new Forecast(opening, overdueReceivable, overduePayable, result);
	}

	private static Money sum(List<DueItem> items, Direction direction, LocalDate from, LocalDate to) {
		return items.stream()
			.filter(item -> item.direction() == direction && !item.dueDate().isBefore(from)
					&& !item.dueDate().isAfter(to))
			.map(DueItem::outstanding)
			.reduce(Money.zero(Money.EUR), Money::plus);
	}

	private DueItem find(UUID id) {
		return items.findById(id)
			.orElseThrow(() -> new NotFoundException("due_item.not_found", "No existe el vencimiento"));
	}

	/** Qué vencimientos lista. */
	public enum Filter {

		OPEN, OVERDUE, SETTLED, ALL;

		public static Optional<Filter> fromParameter(String parameter) {
			return Stream.of(values()).filter(value -> value.name().toLowerCase(Locale.ROOT).equals(parameter)).findFirst();
		}

		Specification<DueItem> matching(LocalDate today) {
			Specification<DueItem> open = (root, criteria, cb) -> cb.lessThan(root.<BigDecimal>get("settled"),
					root.<BigDecimal>get("amount"));
			return switch (this) {
				case OPEN -> open;
				case OVERDUE -> open.and((root, criteria, cb) -> cb.lessThan(root.<LocalDate>get("dueDate"), today));
				case SETTLED -> Specification.not(open);
				case ALL -> Specification.unrestricted();
			};
		}

	}

	/** @param batch la remesa sin cobrar en la que está, o {@code null} */
	public record DueItemView(DueItem item, boolean overdue, boolean hasMandate, Reserved batch) {
	}

	public record Forecast(Money balance, Money overdueReceivable, Money overduePayable, List<Week> weeks) {
	}

	public record Week(LocalDate from, LocalDate to, Money receivable, Money payable, Money balance) {
	}

}
