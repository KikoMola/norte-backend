package com.norte.shared.application.payment;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.norte.shared.application.TenantContext;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;
import com.norte.shared.domain.payment.PaymentInstallment;
import com.norte.shared.domain.payment.PaymentInstallmentRepository;
import com.norte.shared.domain.payment.PaymentMethod;
import com.norte.shared.domain.payment.PaymentMethod.Means;
import com.norte.shared.domain.payment.PaymentMethodRepository;
import com.norte.shared.domain.payment.PaymentTerms;
import com.norte.shared.domain.payment.PaymentTerms.Installment;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Formas de pago del tenant con sus vencimientos (paso 1.12). La forma y sus vencimientos se guardan juntos: cambiar
 * un vencimiento sube la versión de la forma, que es la que viaja en el ETag.
 */
@Service
public class PaymentMethodService {

	private static final UUID NO_METHOD = new UUID(0, 0);

	private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

	private final PaymentMethodRepository methods;

	private final PaymentInstallmentRepository installments;

	private final Clock clock;

	PaymentMethodService(PaymentMethodRepository methods, PaymentInstallmentRepository installments, Clock clock) {
		this.methods = methods;
		this.installments = installments;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<PaymentMethodView> list() {
		List<PaymentMethod> all = methods.findAllOrdered();
		Map<UUID, List<Installment>> byMethod = installments
			.findByPaymentMethodIdInOrderByPosition(all.stream().map(PaymentMethod::id).toList())
			.stream()
			.collect(Collectors.groupingBy(PaymentInstallment::paymentMethodId,
					Collectors.mapping(PaymentInstallment::toInstallment, Collectors.toList())));
		return all.stream()
			.map(method -> new PaymentMethodView(method, new PaymentTerms(byMethod.get(method.id()))))
			.toList();
	}

	@Transactional(readOnly = true)
	public PaymentMethodView get(UUID id) {
		return view(find(id));
	}

	@Transactional(readOnly = true)
	public boolean exists(UUID id) {
		return methods.existsById(id);
	}

	@Transactional
	public PaymentMethodView create(PaymentMethodInput input) {
		Validated valid = validate(input, NO_METHOD);
		PaymentMethod method = PaymentMethod.create(TenantContext.requireTenantId(), valid.name(), valid.means(),
				clock.instant());
		methods.saveAndFlush(method);
		applyDefault(method, valid.byDefault());
		replaceInstallments(method, valid.terms());
		return view(method);
	}

	@Transactional
	public PaymentMethodView update(UUID id, PaymentMethodInput input, long expectedVersion) {
		PaymentMethod method = find(id);
		Validated valid = validate(input, method.id());
		StaleVersionException.check(expectedVersion, method.version());
		method.update(valid.name(), valid.means(), clock.instant());
		applyDefault(method, valid.byDefault());
		replaceInstallments(method, valid.terms());
		methods.saveAndFlush(method);
		return view(method);
	}

	private PaymentMethod find(UUID id) {
		return methods.findById(id)
			.orElseThrow(() -> new NotFoundException("payment_method.not_found", "No existe la forma de pago"));
	}

	/** Solo una por defecto: la anterior deja de serlo, y se escribe, antes de marcar esta. */
	private void applyDefault(PaymentMethod method, boolean byDefault) {
		if (byDefault) {
			methods.findDefault().filter(current -> !current.id().equals(method.id())).ifPresent(current -> {
				current.setDefault(false);
				methods.saveAndFlush(current);
			});
		}
		method.setDefault(byDefault);
		methods.saveAndFlush(method);
	}

	/** Borra los vencimientos y escribe los nuevos; el flush intermedio evita chocar con la clave (forma, posición). */
	private void replaceInstallments(PaymentMethod method, PaymentTerms terms) {
		List<PaymentInstallment> current = installments.findByPaymentMethodIdOrderByPosition(method.id());
		if (current.stream().map(PaymentInstallment::toInstallment).toList().equals(terms.installments())) {
			return;
		}
		installments.deleteAll(current);
		installments.flush();
		var rows = new ArrayList<PaymentInstallment>();
		for (int i = 0; i < terms.installments().size(); i++) {
			rows.add(new PaymentInstallment(method.tenantId(), method.id(), i, terms.installments().get(i)));
		}
		installments.saveAllAndFlush(rows);
	}

	private PaymentMethodView view(PaymentMethod method) {
		return new PaymentMethodView(method, new PaymentTerms(installments.findByPaymentMethodIdOrderByPosition(method.id())
			.stream()
			.map(PaymentInstallment::toInstallment)
			.toList()));
	}

	private Validated validate(PaymentMethodInput input, UUID excludeId) {
		var check = new Violations();
		String name = check.required("name", input.name(), PaymentMethod.NAME_MAX_LENGTH);
		if (name != null && methods.existsByNameIgnoreCaseExcept(name, excludeId)) {
			check.add("name", "payment_method.name.duplicate", "Ya hay una forma de pago con ese nombre.");
		}
		Optional<Means> means = Optional.ofNullable(input.means()).flatMap(Means::fromCode);
		if (means.isEmpty()) {
			check.add("means", "payment_method.means.invalid", "El medio de pago no es válido.");
		}

		List<InstallmentInput> inputs = input.installments() == null ? List.of() : input.installments();
		if (inputs.isEmpty() || inputs.size() > PaymentTerms.MAX_INSTALLMENTS) {
			check.add("installments", "payment_method.installments.size",
					"Tiene que tener entre 1 y " + PaymentTerms.MAX_INSTALLMENTS + " vencimientos.");
		}
		var parsed = new ArrayList<Installment>();
		BigDecimal total = BigDecimal.ZERO;
		Integer previousDays = null;
		for (int i = 0; i < inputs.size(); i++) {
			InstallmentInput installment = inputs.get(i);
			String field = "installments[" + i + "]";
			Integer days = installment.days();
			if (days == null || days < 0 || days > PaymentTerms.MAX_DAYS) {
				check.add(field + ".days", "installment.days.invalid",
						"Tienen que ser entre 0 y " + PaymentTerms.MAX_DAYS + " días.");
				days = null;
			}
			else if (previousDays != null && days <= previousDays) {
				check.add(field + ".days", "installment.days.order",
						"Cada vencimiento tiene que ser posterior al anterior.");
			}
			BigDecimal percentage = parsePercentage(installment.percentage());
			if (percentage == null) {
				check.add(field + ".percentage", "installment.percentage.invalid",
						"Tiene que ser un porcentaje mayor que 0 y hasta 100, con 2 decimales como mucho.");
			}
			else {
				total = total.add(percentage);
			}
			if (days != null && percentage != null) {
				parsed.add(new Installment(days, percentage));
			}
			if (days != null) {
				previousDays = days;
			}
		}
		if (check.isEmpty() && total.compareTo(ONE_HUNDRED) != 0) {
			check.add("installments", "payment_method.installments.total",
					"Los porcentajes de los vencimientos tienen que sumar 100.");
		}
		check.throwIfAny();
		return new Validated(name, means.orElseThrow(), Boolean.TRUE.equals(input.isDefault()),
				new PaymentTerms(parsed));
	}

	private static BigDecimal parsePercentage(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			BigDecimal percentage = new BigDecimal(value.strip());
			boolean valid = percentage.signum() > 0 && percentage.compareTo(ONE_HUNDRED) <= 0
					&& percentage.stripTrailingZeros().scale() <= 2;
			return valid ? percentage : null;
		}
		catch (NumberFormatException ex) {
			return null;
		}
	}

	private record Validated(String name, Means means, boolean byDefault, PaymentTerms terms) {
	}

	/** Una forma de pago tal como llega, sin validar. {@code means} es el código del contrato. */
	public record PaymentMethodInput(String name, String means, Boolean isDefault, List<InstallmentInput> installments) {
	}

	/** Un vencimiento tal como llega; el porcentaje, como texto decimal. */
	public record InstallmentInput(Integer days, String percentage) {
	}

	public record PaymentMethodView(PaymentMethod method, PaymentTerms terms) {
	}

}
