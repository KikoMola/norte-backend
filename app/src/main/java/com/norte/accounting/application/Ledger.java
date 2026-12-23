package com.norte.accounting.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.norte.shared.domain.Money;

/** Sumas de los apuntes y periodos cerrados (pasos 5.3 y 5.4). Lo implementa la infraestructura con SQL. */
public interface Ledger {

	/**
	 * Sumas de cada cuenta con apuntes hasta {@code to}. No cuenta los asientos de regularización, cierre y apertura:
	 * los gastos e ingresos anteriores a {@code yearStart} aparecen en el resultado (129), estén regularizados o no.
	 * @param from desde cuándo cuentan como movimiento; lo anterior es saldo inicial
	 */
	List<AccountSums> sums(LocalDate yearStart, LocalDate from, LocalDate to);

	/** Apuntes de una cuenta entre dos fechas, del más antiguo al más nuevo, con los mismos asientos que {@link #sums}. */
	List<Row> rows(UUID accountId, LocalDate from, LocalDate to);

	/** Cuántos asientos hay en cada ejercicio, y su resultado. */
	List<YearFigures> years();

	/** Bloquea el cierre hasta el final de la transacción y dice hasta qué día está cerrado, si lo está. */
	Optional<LocalDate> lock();

	Optional<LocalDate> lockedUntil();

	void lockUntil(LocalDate date);

	Set<Integer> closedYears();

	void markClosed(int fiscalYear, Instant now);

	/** @param opening saldo antes del periodo; positivo, deudor */
	record AccountSums(String code, Money opening, Money debit, Money credit) {

		public Money balance() {
			return opening.plus(debit).minus(credit);
		}

	}

	record Row(UUID entryId, String number, LocalDate date, String description, Money debit, Money credit) {
	}

	record YearFigures(int year, int entries, Money result) {
	}

}
