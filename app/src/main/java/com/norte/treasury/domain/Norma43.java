package com.norte.treasury.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import com.norte.shared.domain.Iban;
import com.norte.shared.domain.Money;

/**
 * Lee extractos en formato Norma 43 de la AEB (paso 4.5): líneas de 80 posiciones cuyo tipo son las dos primeras. Solo
 * se usan la cabecera de cuenta (11), los movimientos (22), sus conceptos (23) y el final de cuenta (33), con el que se
 * comprueban los totales.
 */
public final class Norma43 {

	private static final String EUR = "978";

	private Norma43() {
	}

	/** @throws InvalidStatementException si no es un Norma 43 correcto */
	public static List<Statement> parse(String content) {
		var statements = new ArrayList<Statement>();
		Builder current = null;
		int number = 0;
		for (String line : content.split("\\R")) {
			number++;
			if (line.isBlank()) {
				continue;
			}
			String padded = String.format("%-80s", line);
			try {
				switch (padded.substring(0, 2)) {
					case "11" -> {
						require(current == null, "falta el final de la cuenta anterior");
						current = new Builder(padded);
					}
					case "22" -> started(current).movement(padded);
					case "23" -> started(current).concept(padded);
					case "33" -> {
						statements.add(started(current).close(padded));
						current = null;
					}
					case "24", "88" -> {
						// Equivalencia en otra divisa y fin de fichero: no aportan nada.
					}
					default -> throw new InvalidStatementException("tipo de registro desconocido");
				}
			}
			catch (InvalidStatementException | NumberFormatException | DateTimeParseException ex) {
				throw new InvalidStatementException("línea " + number + ": "
						+ (ex instanceof InvalidStatementException ? ex.getMessage() : "dato mal formado"));
			}
		}
		require(current == null, "falta el final de la cuenta");
		require(!statements.isEmpty(), "no hay ninguna cuenta");
		return List.copyOf(statements);
	}

	private static Builder started(Builder current) {
		require(current != null, "hay un movimiento fuera de una cuenta");
		return current;
	}

	private static void require(boolean condition, String message) {
		if (!condition) {
			throw new InvalidStatementException(message);
		}
	}

	private static LocalDate date(String yymmdd) {
		return LocalDate.parse("20" + yymmdd, DateTimeFormatter.BASIC_ISO_DATE);
	}

	/** Importe de catorce cifras en céntimos; {@code 1} es debe (sale dinero) y {@code 2}, haber (entra). */
	private static BigDecimal amount(char sign, String cents) {
		BigDecimal value = new BigDecimal(cents).movePointLeft(2);
		return switch (sign) {
			case '1' -> value.negate();
			case '2' -> value;
			default -> throw new InvalidStatementException("signo desconocido");
		};
	}

	private static final class Builder {

		private final String account;

		private final BigDecimal opening;

		private final List<Movement> movements = new ArrayList<>();

		Builder(String line) {
			this.account = line.substring(2, 20);
			this.opening = amount(line.charAt(32), line.substring(33, 47));
			require(line.substring(47, 50).equals(EUR), "la cuenta no está en euros");
		}

		void movement(String line) {
			String document = line.substring(42, 52).strip();
			String references = (line.substring(52, 64).strip() + " " + line.substring(64, 80).strip()).strip();
			movements.add(new Movement(date(line.substring(10, 16)), date(line.substring(16, 22)),
					Money.of(amount(line.charAt(27), line.substring(28, 42)), Money.EUR), references,
					line.substring(22, 27) + "|" + document + "|" + references));
		}

		void concept(String line) {
			require(!movements.isEmpty(), "hay un concepto sin movimiento");
			Movement last = movements.removeLast();
			String text = (line.substring(4, 42).strip() + " " + line.substring(42, 80).strip()).strip();
			movements.add(new Movement(last.operationDate(), last.valueDate(), last.amount(),
					(last.concept() + " " + text).strip(), last.reference()));
		}

		Statement close(String line) {
			BigDecimal closing = amount(line.charAt(58), line.substring(59, 73));
			BigDecimal moved = movements.stream()
				.map(movement -> movement.amount().amount())
				.reduce(BigDecimal.ZERO, BigDecimal::add);
			require(opening.add(moved).compareTo(closing) == 0, "los movimientos no suman el saldo final");
			return new Statement(account, List.copyOf(movements));
		}

	}

	/** @param account banco, oficina y número (dieciocho cifras), sin los dígitos de control */
	public record Statement(String account, List<Movement> movements) {

		/** Si es de esa cuenta española. */
		public boolean belongsTo(Iban iban) {
			String value = iban.value();
			return value.startsWith("ES") && (value.substring(4, 12) + value.substring(14)).equals(account);
		}

	}

	/** @param reference códigos y documento del banco: con lo demás, distinguen un movimiento de otro */
	public record Movement(LocalDate operationDate, LocalDate valueDate, Money amount, String concept,
			String reference) {
	}

	/** El fichero no es un Norma 43 o está cortado. */
	public static final class InvalidStatementException extends RuntimeException {

		InvalidStatementException(String message) {
			super(message);
		}

	}

}
