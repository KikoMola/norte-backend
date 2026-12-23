package com.norte.treasury.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Dígitos de control del identificador de acreedor SEPA (paso 4.4). */
class CreditorIdTests {

	@Test
	void theCheckDigitsIgnoreTheBankSuffix() {
		assertThat(CreditorId.of("DE98 ZZZ 09999999999").value()).isEqualTo("DE98ZZZ09999999999");
		assertThat(CreditorId.of("DE98001 09999999999").value()).isEqualTo("DE9800109999999999");
	}

	@Test
	void wrongCheckDigitsAreRejected() {
		assertThatThrownBy(() -> CreditorId.of("DE97ZZZ09999999999")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> CreditorId.of("ES")).isInstanceOf(IllegalArgumentException.class);
	}

}
