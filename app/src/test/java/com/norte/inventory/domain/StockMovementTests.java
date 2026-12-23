package com.norte.inventory.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.norte.inventory.domain.StockMovement.Kind;
import org.junit.jupiter.api.Test;

/** Un movimiento se deshace con otro igual y contrario (paso 7.2). */
class StockMovementTests {

	@Test
	void undoingKeepsTheDocumentAndFlipsTheQuantity() {
		StockMovement delivery = StockMovement.ofDocument(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
				LocalDate.of(2026, 11, 3), Kind.DELIVERY, new BigDecimal("-4"), UUID.randomUUID(), "A2026-00001",
				Instant.EPOCH);

		StockMovement undone = delivery.undo(Instant.EPOCH);

		assertThat(undone.quantity()).isEqualByComparingTo("4");
		assertThat(undone.isVoided()).isTrue();
		assertThat(undone.documentId()).isEqualTo(delivery.documentId());
	}

	@Test
	void aMovementNeedsAQuantity() {
		assertThatThrownBy(() -> StockMovement.manual(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
				LocalDate.of(2026, 11, 3), Kind.ADJUSTMENT, BigDecimal.ZERO, null, Instant.EPOCH))
			.isInstanceOf(IllegalArgumentException.class);
	}

}
