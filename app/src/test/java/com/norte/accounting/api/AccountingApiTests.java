package com.norte.accounting.api;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import com.norte.shared.domain.access.BusinessModule;
import com.norte.support.ApiTest;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** Plan contable, asientos, libros y cierres de punta a punta (hito 5). */
class AccountingApiTests extends ApiTest {

	@Test
	void anInvoiceAndItsPaymentsPostThemselves() throws Exception {
		String invoice = issuedInvoice(customer(), "100");
		waitForEntries(1);
		getAs("/journal-entries").andExpect(jsonPath("$.items[0].kind").value("automatic"))
			.andExpect(jsonPath("$.items[0].source.id").value(invoice))
			.andExpect(jsonPath("$.items[0].total.amount").value("121.00"))
			.andExpect(jsonPath("$.items[0].lines[*].account.code").value(containsInAnyOrder("430", "705", "477")));

		String payment = read(postAs("/invoices/" + invoice + "/payments",
				"{\"paidOn\": \"2026-12-01\", \"amount\": %s}".formatted(money("121")))
			.andExpect(status().isCreated()), "$.payments[0].id");
		waitForEntries(2);
		balance("572", "121.00");
		balance("430", "0.00");

		// Quitar el cobro lo anula con otro asiento, y repetir la contabilización no añade nada.
		mvc.perform(delete(API + "/invoices/" + invoice + "/payments/" + payment).with(userOf(TENANT_A)))
			.andExpect(status().is2xxSuccessful());
		waitForEntries(3);
		balance("572", "0.00");
		provisioning.provisionData(TENANT_A, "Tenant A", null, Set.of(BusinessModule.values()));
		waitForEntries(3);
		getAs("/journal-entries?kind=automatic").andExpect(jsonPath("$.items", hasSize(2)));
	}

	@Test
	void aLateInvoiceGoesToTheFirstOpenDay() throws Exception {
		putLock("\"2026-11-15\"").andExpect(status().isUnprocessableContent());
		putLock("\"2026-11-30\"").andExpect(status().isOk())
			.andExpect(jsonPath("$.lockedUntil").value("2026-11-30"));
		registeredBill("100");
		waitForEntries(1);
		getAs("/journal-entries").andExpect(jsonPath("$.items[0].date").value("2026-12-01"));

		entry("2026-11-30", "572", "100", "430", "100").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("journal_entry.date.locked"));
		putLock("null").andExpect(status().isOk());
		entry("2026-11-30", "572", "100", "430", "100").andExpect(status().isCreated());
	}

	@Test
	void aManualEntryBalancesAndIsReversedOnce() throws Exception {
		entry("2026-10-01", "626", "12", "572", "11").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("journal_entry.unbalanced"));
		var created = entry("2026-10-01", "626", "12", "572", "12");
		created.andExpect(status().isCreated()).andExpect(jsonPath("$.number").value("AS2026-00001"));
		String entry = id(created);

		postAs("/journal-entries/" + entry + "/reverse", "").andExpect(status().isCreated())
			.andExpect(jsonPath("$.reverses.id").value(entry));
		postAs("/journal-entries/" + entry + "/reverse", "").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("journal_entry.reversed"));
		getAs("/journal-entries/" + entry).andExpect(jsonPath("$.reversedBy.number").value("AS2026-00002"));

		getAs("/accounts/" + account("572") + "/ledger?from=2026-10-01&to=2026-10-31").andExpect(status().isOk())
			.andExpect(jsonPath("$.rows[*].balance.amount").value(contains("-12.00", "0.00")));
		getAs("/accounts/" + account("572") + "/ledger?from=2026-10-01&to=2028-10-31")
			.andExpect(status().isUnprocessableContent());
	}

	@Test
	void closingAYearCarriesItsBalancesOver() throws Exception {
		entry("2024-05-01", "572", "3000", "100", "3000").andExpect(status().isCreated());
		entry("2024-06-01", "572", "500", "705", "500").andExpect(status().isCreated());
		entry("2024-07-01", "626", "20", "572", "20").andExpect(status().isCreated());
		entry("2025-02-01", "626", "5", "572", "5").andExpect(status().isCreated());

		// Sin cerrar 2024, su resultado ya sale en la 129 de 2025.
		balance("129", "-480.00", "2025-01-01", "2025-12-31");
		postAs("/fiscal-years/2025/close", "").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("fiscal_year.previous_open"));
		postAs("/fiscal-years/2024/close", "").andExpect(status().isOk())
			.andExpect(jsonPath("$.lockedUntil").value("2024-12-31"))
			.andExpect(jsonPath("$.items[?(@.year == 2024)].closed").value(true))
			.andExpect(jsonPath("$.items[?(@.year == 2024)].result.amount").value("480.00"));

		getAs("/journal-entries?to=2025-01-01").andExpect(jsonPath("$.items", hasSize(6)))
			.andExpect(jsonPath("$.items[0].kind").value("opening"))
			.andExpect(jsonPath("$.items[0].total.amount").value("3480.00"));
		balance("129", "-480.00", "2025-01-01", "2025-12-31");
		balance("572", "3475.00", "2025-01-01", "2025-12-31");
		balance("705", "-500.00", "2024-01-01", "2024-12-31");

		postAs("/fiscal-years/2024/close", "").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("fiscal_year.closed"));
		putLock("null").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("accounting_lock.year_closed"));
	}

	@Test
	void accountsUsedByAutomaticEntriesStay() throws Exception {
		String id = account("430");
		var account = getAs("/accounts/" + id);
		putAs("/accounts/" + id, "{\"name\": \"Clientes\", \"archived\": true}", etag(account))
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("account.automatic"));
		postAs("/accounts", "{\"code\": \"5721\", \"name\": \"Banco Norte\"}").andExpect(status().isCreated())
			.andExpect(jsonPath("$.nature").value("balance"));
		postAs("/accounts", "{\"code\": \"5721\", \"name\": \"Otra\"}").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("account.code.duplicate"));
	}

	@Test
	void anotherTenantSeesNothing() throws Exception {
		entry("2026-10-01", "626", "12", "572", "12").andExpect(status().isCreated());
		getAsOther("/journal-entries").andExpect(status().isOk()).andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/trial-balance").andExpect(jsonPath("$.rows", hasSize(0)));
		getAsOther("/accounts/" + account("572")).andExpect(status().isNotFound());
	}

	private ResultActions entry(String date, String debitCode, String debit, String creditCode, String credit)
			throws Exception {
		return postAs("/journal-entries", """
				{"date": "%s", "description": "Prueba", "lines": [
				  {"accountId": "%s", "debit": %s}, {"accountId": "%s", "credit": %s}]}""".formatted(date,
				account(debitCode), money(debit), account(creditCode), money(credit)));
	}

	private String account(String code) throws Exception {
		List<String> ids = read(getAs("/accounts"), "$.items[?(@.code == '" + code + "')].id");
		return ids.getFirst();
	}

	private void balance(String code, String amount) throws Exception {
		balance(code, amount, "2026-01-01", "2026-12-31");
	}

	private void balance(String code, String amount, String from, String to) throws Exception {
		getAs("/trial-balance?from=" + from + "&to=" + to)
			.andExpect(jsonPath("$.rows[?(@.account.code == '" + code + "')].balance.amount").value(amount));
	}

	private ResultActions putLock(String date) throws Exception {
		return mvc.perform(put(API + "/accounting-lock").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"lockedUntil\": " + date + "}"));
	}

	private void waitForEntries(int total) {
		await().atMost(Duration.ofSeconds(10))
			.untilAsserted(() -> getAs("/journal-entries").andExpect(jsonPath("$.items", hasSize(total))));
	}

}
