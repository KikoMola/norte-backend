package com.norte.treasury.domain;

import java.math.BigDecimal;

/** Escribe un Norma 43 de una cuenta para los tests. */
public final class StatementFile {

	private final String account;

	private final BigDecimal opening;

	private BigDecimal balance;

	private final StringBuilder lines = new StringBuilder();

	private StatementFile(String iban, String opening) {
		this.account = iban.substring(4, 12) + iban.substring(14);
		this.opening = new BigDecimal(opening);
		this.balance = this.opening;
	}

	public static StatementFile of(String iban, String opening) {
		return new StatementFile(iban, opening);
	}

	public StatementFile movement(String date, String amount, String concept, String reference) {
		var value = new BigDecimal(amount);
		balance = balance.add(value);
		String day = date.substring(2).replace("-", "");
		lines.append(line("22    " + account.substring(4, 8) + day + day + "04" + "007" + money(value) + "0000000000"))
			.append(line("2301" + String.format("%-38s%-38s", concept, reference)));
		return this;
	}

	public String content() {
		return line("11" + account + "261101261130" + money(opening) + "9783" + "NORTE DEMO") + lines
				+ line("33" + account + "00000" + "0".repeat(14) + "00000" + "0".repeat(14) + money(balance) + "978")
				+ line("88" + "9".repeat(18) + "000005");
	}

	private static String money(BigDecimal value) {
		return (value.signum() < 0 ? "1" : "2") + String.format("%014d", value.abs().movePointRight(2).longValueExact());
	}

	private static String line(String text) {
		return String.format("%-80s%n", text);
	}

}
