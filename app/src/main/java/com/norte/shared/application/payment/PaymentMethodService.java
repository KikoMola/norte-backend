package com.norte.shared.application.payment;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.norte.shared.application.TenantContext;
import com.norte.shared.application.validation.Violations;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.error.NotFoundException;
import com.norte.shared.domain.error.StaleVersionException;
import com.norte.shared.domain.error.ValidationException;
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

	/** Cómo se paga con esa forma de pago; vacío si no hay o ya no existe. */
	@Transactional(readOnly = true)
	public Optional<Means> meansOf(UUID id) {
		return id == null ? Optional.empty() : methods.findById(id).map(PaymentMethod::means);
	}

	/** La elegida o, sin ella, la que el tenant tenga por defecto. */
	@Transactional(readOnly = true)
	public PaymentMethodView resolve(Optional<UUID> chosen) {
		return chosen.map(this::get)
			.or(() -> list().stream().filter(view -> view.method().isDefault()).findFirst())
			.orElseThrow(() -> ValidationException.of("paymentMethodId", "invoice.payment_method.missing",
					"No hay forma de pago: elige una o marca una por defecto en Ajustes."));
	}

	/** Reglas de un cobro (paso 1.17) o de un pago (4.2): fecha, importe dentro de lo pendiente, forma de pago y nota. */
	@Transactional(readOnly = true)
	public ValidSettlement validateSettlement(Violations check, LocalDate paidOn, LocalDate issueDate,
			BigDecimal rawAmount, Money outstanding, UUID paymentMethodId, String rawNote) {
		if (paidOn == null) {
			check.add("paidOn", "required", "Este campo es obligatorio.");
		}
		else if (paidOn.isBefore(issueDate)) {
			check.add("paidOn", "payment.before_issue", "No puede ser anterior a la fecha de la factura.");
		}
		Money amount = null;
		if (rawAmount == null || rawAmount.signum() <= 0 || rawAmount.stripTrailingZeros().scale() > 2) {
			check.add("amount", "payment.amount.invalid", "Tiene que ser un importe mayor que cero, en céntimos.");
		}
		else {
			amount = Money.of(rawAmount, Money.EUR);
			if (amount.isGreaterThan(outstanding)) {
				check.add("amount", "payment.amount.exceeds", "No puede pasar de lo que queda pendiente.");
			}
		}
		if (paymentMethodId != null && !exists(paymentMethodId)) {
			check.add("paymentMethodId", "payment_method.not_found", "No existe esa forma de pago.");
		}
		return new ValidSettlement(amount, check.optional("note", rawNote, 200));
	}

	/** Un cobro o pago ya validado; {@code amount} es {@code null} si no era correcto. */
	public record ValidSettlement(Money amount, String note) {
	}

	@Transactional
	public PaymentMethodView create(PaymentMethodInput input) {
		Validated valid = validate(input, NO_METHOD);
		PaymentMethod created = PaymentMethod.create(TenantContext.requireTenantId(), valid.name(), valid.means(),
				clock.instant());
		applyDefault(created, valid.byDefault());
		// Se sigue con la instancia que devuelve el repositorio: con un id ya asignado puede ser una copia gestionada.
		PaymentMethod method = methods.saveAndFlush(created);
		replaceInstallments(method, valid.terms());
		return view(method);
	}

	@Transactional
	public PaymentMethodView update(UUID id, PaymentMethodInput input, long expectedVersion) {
		PaymentMethod method = find(id);
		Validated valid = validate(input, method.id());
		StaleVersionException.check(expectedVersion, method.version());
		// Primero el «por defecto»: su consulta vacía la sesión y, si la forma ya estuviera cambiada, subiría su versión
		// dos veces en una sola edición.
		applyDefault(method, valid.byDefault());
		method.update(valid.name(), valid.means(), clock.instant());
		method = methods.saveAndFlush(method);
		replaceInstallments(method, valid.terms());
		return view(method);
	}

	private PaymentMethod find(UUID id) {
		return methods.findById(id)
			.orElseThrow(() -> new NotFoundException("payment_method.not_found", "No existe la forma de pago"));
	}

	/**
	 * Solo una por defecto: si esta pasa a serlo, la anterior deja de serlo y se escribe antes, porque el índice único
	 * lo comprueba fila a fila. La propia forma la guarda quien llama.
	 */
	private void applyDefault(PaymentMethod method, boolean byDefault) {
		if (byDefault) {
			methods.findDefault().filter(current -> !current.id().equals(method.id())).ifPresent(current -> {
				current.setDefault(false);
				methods.saveAndFlush(current);
			});
		}
		method.setDefault(byDefault);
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
