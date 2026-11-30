package com.norte.shared.api;

import java.net.URI;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.norte.contract.api.PaymentMethodsApi;
import com.norte.contract.model.PaymentInstallmentDto;
import com.norte.contract.model.PaymentMeansDto;
import com.norte.contract.model.PaymentMethodDto;
import com.norte.contract.model.PaymentMethodInputDto;
import com.norte.contract.model.PaymentMethodListDto;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.application.payment.PaymentMethodService;
import com.norte.shared.application.payment.PaymentMethodService.InstallmentInput;
import com.norte.shared.application.payment.PaymentMethodService.PaymentMethodInput;
import com.norte.shared.application.payment.PaymentMethodService.PaymentMethodView;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.payment.PaymentMethod;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** Formas de pago con sus vencimientos, en Ajustes (paso 1.12). */
@RestController
class PaymentMethodsController implements PaymentMethodsApi {

	private static final String PATH = "/api/v1/settings/payment-methods/";

	private final PaymentMethodService paymentMethods;

	PaymentMethodsController(PaymentMethodService paymentMethods) {
		this.paymentMethods = paymentMethods;
	}

	@Override
	@RequiresPermission(Permission.SETTINGS_READ)
	public ResponseEntity<PaymentMethodListDto> listPaymentMethods() {
		return ResponseEntity
			.ok(new PaymentMethodListDto(paymentMethods.list().stream().map(PaymentMethodsController::toDto).toList()));
	}

	@Override
	@RequiresPermission(Permission.SETTINGS_EDIT)
	public ResponseEntity<PaymentMethodDto> createPaymentMethod(PaymentMethodInputDto body, UUID idempotencyKey) {
		PaymentMethodView created = paymentMethods.create(toInput(body));
		return ResponseEntity.created(URI.create(PATH + created.method().id()))
			.eTag(ETags.of(created.method().version()))
			.body(toDto(created));
	}

	@Override
	@RequiresPermission(Permission.SETTINGS_READ)
	public ResponseEntity<PaymentMethodDto> getPaymentMethod(UUID paymentMethodId) {
		return response(paymentMethods.get(paymentMethodId));
	}

	@Override
	@RequiresPermission(Permission.SETTINGS_EDIT)
	public ResponseEntity<PaymentMethodDto> updatePaymentMethod(String ifMatch, UUID paymentMethodId,
			PaymentMethodInputDto body) {
		return response(paymentMethods.update(paymentMethodId, toInput(body), ETags.parse(ifMatch)));
	}

	private static ResponseEntity<PaymentMethodDto> response(PaymentMethodView view) {
		return ResponseEntity.ok().eTag(ETags.of(view.method().version())).body(toDto(view));
	}

	private static PaymentMethodInput toInput(PaymentMethodInputDto body) {
		List<InstallmentInput> installments = body.getInstallments() == null ? List.of()
				: body.getInstallments()
					.stream()
					.map(installment -> new InstallmentInput(installment.getDays(), installment.getPercentage()))
					.toList();
		return new PaymentMethodInput(body.getName(), body.getMeans() == null ? null : body.getMeans().getValue(),
				body.getIsDefault(), installments);
	}

	static PaymentMethodDto toDto(PaymentMethodView view) {
		PaymentMethod method = view.method();
		var installments = view.terms()
			.installments()
			.stream()
			.map(installment -> new PaymentInstallmentDto(installment.days(),
					installment.percentage().stripTrailingZeros().toPlainString()))
			.toList();
		var dto = new PaymentMethodDto(method.name(), PaymentMeansDto.fromValue(method.means().code()), installments,
				method.id(), method.createdAt().atOffset(ZoneOffset.UTC), method.updatedAt().atOffset(ZoneOffset.UTC));
		dto.setIsDefault(method.isDefault());
		return dto;
	}

}
