package com.norte.accounting.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Plan contable inicial (paso 5.1). */
class ChartOfAccountsTests {

	@Test
	void everyInitialCodeIsValidAndIncludesTheAutomaticOnes() {
		assertThat(ChartOfAccounts.INITIAL.keySet()).allMatch(Account::isCode).containsAll(ChartOfAccounts.AUTOMATIC);
		assertThat(ChartOfAccounts.INITIAL).containsEntry("572", "Bancos");
	}

}
