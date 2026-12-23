package com.norte.treasury.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

import com.norte.shared.domain.Iban;
import com.norte.shared.domain.Money;
import com.norte.treasury.domain.Norma43.InvalidStatementException;
import com.norte.treasury.domain.Norma43.Statement;
import org.junit.jupiter.api.Test;

/** Lectura de extractos Norma 43 (paso 4.5). */
class Norma43Tests {

	@Test
	void readsMovementsWithTheirSignDatesAndConcepts() {
		List<Statement> statements = Norma43.parse(StatementFile.of("ES9121000418450200051332", "1000.00")
			.movement("2026-11-03", "121.00", "TRANSFERENCIA TURIA", "F2026-0001")
			.movement("2026-11-04", "-35.50", "COMISION", "")
			.content());

		assertThat(statements).hasSize(1);
		Statement statement = statements.getFirst();
		assertThat(statement.belongsTo(Iban.of("ES91 2100 0418 4502 0005 1332"))).isTrue();
		assertThat(statement.belongsTo(Iban.of("ES7921000813610123456789"))).isFalse();
		assertThat(statement.movements()).hasSize(2);
		assertThat(statement.movements().get(0).amount()).isEqualTo(Money.euros("121"));
		assertThat(statement.movements().get(0).operationDate()).isEqualTo(LocalDate.of(2026, 11, 3));
		assertThat(statement.movements().get(0).concept()).isEqualTo("TRANSFERENCIA TURIA F2026-0001");
		assertThat(statement.movements().get(1).amount()).isEqualTo(Money.euros("-35.50"));
	}

	@Test
	void aTruncatedOrAlteredFileIsRejected() {
		String content = StatementFile.of("ES9121000418450200051332", "1000.00")
			.movement("2026-11-03", "121.00", "TRANSFERENCIA", "")
			.content();

		assertThatThrownBy(() -> Norma43.parse(content.lines().limit(2).collect(Collectors.joining("\n"))))
			.isInstanceOf(InvalidStatementException.class)
			.hasMessageContaining("falta el final");
		assertThatThrownBy(() -> Norma43.parse(content.replace("00000000012100", "00000000012101")))
			.isInstanceOf(InvalidStatementException.class)
			.hasMessageContaining("no suman");
		assertThatThrownBy(() -> Norma43.parse("hola")).isInstanceOf(InvalidStatementException.class);
	}

}
