package com.norte.catalog.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.norte.catalog.domain.PriceList;
import com.norte.catalog.domain.PriceList.Price;
import com.norte.catalog.domain.PriceList.Rule;
import com.norte.catalog.domain.PriceListCustomer;
import com.norte.catalog.domain.PriceListCustomerRepository;
import com.norte.catalog.domain.PriceListRepository;
import com.norte.catalog.domain.PriceListRepository.Summary;
import com.norte.catalog.domain.Product.Details;
import com.norte.catalog.domain.ProductFamilyRepository;
import com.norte.catalog.domain.ProductRepository;
import com.norte.parties.Companies;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.Percentage;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Tarifas de venta y el precio de un producto para un cliente (paso 3.2). */
@Service
public class PriceListService {

	private static final UUID NO_LIST = new UUID(0, 0);

	private final PriceListRepository lists;

	private final PriceListCustomerRepository customers;

	private final ProductRepository products;

	private final ProductFamilyRepository families;

	private final Companies companies;

	private final Clock clock;

	PriceListService(PriceListRepository lists, PriceListCustomerRepository customers, ProductRepository products,
			ProductFamilyRepository families, Companies companies, Clock clock) {
		this.lists = lists;
		this.customers = customers;
		this.products = products;
		this.families = families;
		this.companies = companies;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<Summary> list() {
		return lists.summaries();
	}

	@Transactional(readOnly = true)
	public PriceListView get(UUID id) {
		return view(find(id));
	}

	@Transactional
	public PriceListView create(PriceListInput input) {
		Valid valid = validate(input, NO_LIST);
		PriceList list = lists.saveAndFlush(PriceList.create(TenantContext.requireTenantId(), valid.name(),
				valid.discount(), valid.rules(), clock.instant()));
		assign(list, valid.customerIds());
		return view(list);
	}

	@Transactional
	public PriceListView update(UUID id, PriceListInput input, long expectedVersion) {
		PriceList list = find(id);
		StaleVersionException.check(expectedVersion, list.version());
		Valid valid = validate(input, id);
		list.update(valid.name(), valid.discount(), valid.rules(), clock.instant());
		list = lists.saveAndFlush(list);
		assign(list, valid.customerIds());
		return view(list);
	}

	@Transactional
	public void delete(UUID id) {
		PriceList list = find(id);
		customers.deleteAll(customers.findByPriceListId(id));
		lists.delete(list);
	}

	/** Lo que paga un cliente por un producto: el de su tarifa o, si no tiene, el del catálogo. */
	@Transactional(readOnly = true)
	public ProductPrice priceFor(UUID productId, UUID customerId) {
		Details details = products.findById(productId)
			.orElseThrow(() -> new NotFoundException("product.not_found", "No existe el producto"))
			.details();
		Money catalogPrice = Money.of(details.unitPrice(), Money.EUR);
		Optional<PriceList> list = Optional.ofNullable(customerId)
			.flatMap(customers::findById)
			.flatMap(customer -> lists.findById(customer.priceListId()));
		return list
			.map(found -> new ProductPrice(found.priceOf(productId, details.familyId(), catalogPrice), found.id(),
					found.name()))
			.orElseGet(() -> new ProductPrice(new Price(catalogPrice, Percentage.ZERO), null, null));
	}

	/** Deja a la tarifa exactamente con esos clientes; el que tenía otra cambia a esta. */
	private void assign(PriceList list, Set<UUID> customerIds) {
		customers.deleteAll(customers.findByPriceListId(list.id())
			.stream()
			.filter(customer -> !customerIds.contains(customer.companyId()))
			.toList());
		for (UUID customerId : customerIds) {
			customers.findById(customerId)
				.ifPresentOrElse(customer -> customer.moveTo(list.id()),
						() -> customers.save(new PriceListCustomer(list.tenantId(), customerId, list.id())));
		}
		customers.flush();
	}

	private PriceList find(UUID id) {
		return lists.findById(id)
			.orElseThrow(() -> new NotFoundException("price_list.not_found", "No existe la tarifa"));
	}

	private PriceListView view(PriceList list) {
		list.rules();
		Map<UUID, String> names = companies
			.names(customers.findByPriceListId(list.id()).stream().map(PriceListCustomer::companyId).toList());
		return new PriceListView(list, names.entrySet()
			.stream()
			.sorted(Map.Entry.comparingByValue(String.CASE_INSENSITIVE_ORDER))
			.toList());
	}

	private Valid validate(PriceListInput input, UUID id) {
		var check = new Violations();
		String name = check.required("name", input.name(), PriceList.NAME_MAX_LENGTH);
		if (name != null && lists.existsByName(name, id)) {
			check.add("name", "price_list.name.duplicate", "Ya hay una tarifa con ese nombre.");
		}
		Percentage discount = input.discount() == null ? Percentage.ZERO : rate(check, "discount", input.discount());
		if (input.rules().size() > PriceList.MAX_RULES) {
			check.add("rules", "price_list.rules.size", "Como mucho " + PriceList.MAX_RULES + " reglas.");
		}
		var rules = new ArrayList<Rule>();
		var targets = new HashSet<UUID>();
		for (int i = 0; i < input.rules().size(); i++) {
			validRule(check, "rules[" + i + "]", input.rules().get(i), targets).ifPresent(rules::add);
		}
		var customerIds = new LinkedHashSet<>(input.customerIds());
		if (companies.names(customerIds).size() != customerIds.size()) {
			check.add("customerIds", "invoice.customer.invalid", "Algún cliente no existe.");
		}
		check.throwIfAny();
		return new Valid(name, discount, rules, customerIds);
	}

	private Optional<Rule> validRule(Violations check, String field, RuleInput rule, Set<UUID> targets) {
		if ((rule.productId() == null) == (rule.familyId() == null)) {
			check.add(field + ".productId", "price_list.rule.target", "Elige un producto o una familia.");
			return Optional.empty();
		}
		boolean product = rule.productId() != null;
		UUID target = product ? rule.productId() : rule.familyId();
		String targetField = field + (product ? ".productId" : ".familyId");
		if (product ? !products.existsById(target) : !families.existsById(target)) {
			check.add(targetField, "price_list.rule.target", "El producto o la familia no existe.");
		}
		else if (!targets.add(target)) {
			check.add(targetField, "price_list.rule.duplicate", "Ya hay una regla para eso.");
		}
		if ((rule.unitPrice() == null) == (rule.discount() == null) || !product && rule.unitPrice() != null) {
			check.add(field + (product ? ".unitPrice" : ".discount"), "price_list.rule.value",
					product ? "Pon un precio o un descuento, no los dos." : "Una familia lleva un descuento.");
			return Optional.empty();
		}
		if (rule.unitPrice() != null) {
			int before = check.size();
			check.amount(field + ".unitPrice", rule.unitPrice());
			return check.size() > before ? Optional.empty()
					: Optional.of(new Rule(rule.productId(), null, Money.of(rule.unitPrice(), Money.EUR), null));
		}
		Percentage discount = rate(check, field + ".discount", rule.discount());
		return Optional.ofNullable(discount).map(valid -> new Rule(rule.productId(), rule.familyId(), null, valid));
	}

	private static Percentage rate(Violations check, String field, BigDecimal value) {
		try {
			return new Percentage(value);
		}
		catch (IllegalArgumentException ex) {
			check.add(field, "rate.invalid", "Tiene que ser un porcentaje entre 0 y 100.");
			return null;
		}
	}

	private record Valid(String name, Percentage discount, List<Rule> rules, Set<UUID> customerIds) {
	}

	/** Una tarifa tal como llega, sin validar. */
	public record PriceListInput(String name, BigDecimal discount, List<RuleInput> rules, List<UUID> customerIds) {
	}

	public record RuleInput(UUID productId, UUID familyId, BigDecimal unitPrice, BigDecimal discount) {
	}

	/** @param customers id y nombre, por nombre */
	public record PriceListView(PriceList list, List<Map.Entry<UUID, String>> customers) {
	}

	/** @param listId tarifa de la que sale; {@code null} si es el precio del catálogo */
	public record ProductPrice(Price price, UUID listId, String listName) {
	}

}
