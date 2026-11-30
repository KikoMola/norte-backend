package com.norte.shared.application.payment;

import java.util.List;
import java.util.UUID;

import com.norte.shared.application.TenantSeeder;
import com.norte.shared.application.payment.PaymentMethodService.InstallmentInput;
import com.norte.shared.application.payment.PaymentMethodService.PaymentMethodInput;
import com.norte.shared.domain.payment.PaymentMethodRepository;

import org.springframework.stereotype.Component;

/**
 * Formas de pago iniciales en el alta de tenant (pasos 1.1 y 1.12). Cada tenant las ajusta después en Ajustes.
 * Idempotente: si el tenant ya tiene formas de pago, no toca nada.
 */
@Component
class PaymentMethodSeeder implements TenantSeeder {

	private static final List<PaymentMethodInput> INITIAL = List.of(
			new PaymentMethodInput("Transferencia al contado", "transfer", true, List.of(new InstallmentInput(0, "100"))),
			new PaymentMethodInput("Transferencia a 30 días", "transfer", false,
					List.of(new InstallmentInput(30, "100"))),
			new PaymentMethodInput("Recibo domiciliado a 30 y 60 días", "direct_debit", false,
					List.of(new InstallmentInput(30, "50"), new InstallmentInput(60, "50"))),
			new PaymentMethodInput("Tarjeta", "card", false, List.of(new InstallmentInput(0, "100"))),
			new PaymentMethodInput("Efectivo", "cash", false, List.of(new InstallmentInput(0, "100"))));

	private final PaymentMethodRepository methods;

	private final PaymentMethodService service;

	PaymentMethodSeeder(PaymentMethodRepository methods, PaymentMethodService service) {
		this.methods = methods;
		this.service = service;
	}

	@Override
	public void seed(UUID tenantId, String tenantName) {
		if (methods.count() == 0) {
			INITIAL.forEach(service::create);
		}
	}

}
