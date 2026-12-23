package com.norte.treasury.api;

import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.List;

import com.norte.support.ApiTest;
import com.norte.treasury.domain.StatementFile;
import org.junit.jupiter.api.Test;

import org.springframework.test.web.servlet.ResultActions;

/** Vencimientos, remesas y conciliación de punta a punta (pasos 4.3 a 4.5). */
class TreasuryApiTests extends ApiTest {

	private static final String IBAN = "ES9121000418450200051332";

	@Test
	void dueItemsFollowTheirInvoices() throws Exception {
		String invoice = issuedInvoice(customer(), "100");
		String bill = registeredBill("200");
		waitForDueItems(2);

		var receivables = getAs("/due-items?direction=receivable");
		receivables.andExpect(jsonPath("$.items", hasSize(1)))
			.andExpect(jsonPath("$.items[0].invoice.id").value(invoice))
			.andExpect(jsonPath("$.items[0].outstanding.amount").value("121.00"))
			.andExpect(jsonPath("$.items[0].hasMandate").value(false));
		String item = read(receivables, "$.items[0].id");

		postAs("/due-items/" + item + "/settle", payment("21")).andExpect(status().isOk())
			.andExpect(jsonPath("$.outstanding.amount").value("100.00"));
		getAs("/invoices/" + invoice).andExpect(jsonPath("$.totals.paid.amount").value("21.00"));
		postAs("/due-items/" + item + "/settle", payment("100.01")).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("payment.amount.exceeds"));

		// Pagar desde la factura también llega aquí, por el evento.
		postAs("/supplier-invoices/" + bill + "/payments", payment("242")).andExpect(status().isCreated());
		waitForDueItems(1);
		getAs("/due-items?status=settled").andExpect(jsonPath("$.items[*].direction").value(contains("payable")));
	}

	@Test
	void theForecastStartsFromTheBankBalance() throws Exception {
		account();
		issuedInvoice(customer(), "100");
		waitForDueItems(1);

		getAs("/treasury/forecast?weeks=2").andExpect(status().isOk())
			.andExpect(jsonPath("$.balance.amount").value("1000.00"))
			.andExpect(jsonPath("$.weeks", hasSize(2)));
	}

	@Test
	void aBatchIsSentSettledAndPartlyReturned() throws Exception {
		String account = account();
		String customer = customer();
		String first = issuedInvoice(customer, "100");
		issuedInvoice(customer, "50");
		waitForDueItems(2);
		List<String> items = read(getAs("/due-items"), "$.items[*].id");
		String body = """
				{"bankAccountId": "%s", "chargeDate": "2099-01-15", "dueItemIds": ["%s", "%s"]}""".formatted(account,
				items.get(0), items.get(1));

		postAs("/direct-debit-batches", body).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[*].code").value(contains("batch.item.no_mandate", "batch.item.no_mandate")));
		mandate(customer, "M-1");
		String renewed = id(mandate(customer, "M-2"));
		getAs("/direct-debit-mandates?companyId=" + customer).andExpect(jsonPath("$.items", hasSize(2)))
			.andExpect(jsonPath("$.items[0].id").value(renewed))
			.andExpect(jsonPath("$.items[*].active").value(contains(true, false)));

		var created = postAs("/direct-debit-batches", body);
		created.andExpect(status().isCreated())
			.andExpect(jsonPath("$.total.amount").value("181.50"))
			.andExpect(jsonPath("$.status").value("open"));
		String batch = id(created);
		getAs("/direct-debit-batches/" + batch + "/file").andExpect(status().isOk())
			.andExpect(jsonPath("$.url").isNotEmpty());
		getAs("/due-items").andExpect(jsonPath("$.items[0].batch.id").value(batch));
		postAs("/due-items/" + items.getFirst() + "/settle", payment("1")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("due_item.in_batch"));
		postAs("/direct-debit-batches", body).andExpect(status().isUnprocessableContent());

		postAs("/direct-debit-batches/" + batch + "/settle", "").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("settled"));
		getAs("/invoices/" + first).andExpect(jsonPath("$.paymentStatus").value("paid"));
		mvc.perform(delete(API + "/direct-debit-batches/" + batch).with(userOf(TENANT_A)))
			.andExpect(status().isConflict());

		String returned = read(getAs("/direct-debit-batches/" + batch),
				"$.items[?(@.invoice.id == '" + first + "')].dueItemId").toString().replaceAll("[\\[\\]\"]", "");
		postAs("/direct-debit-batches/" + batch + "/items/" + returned + "/return", "").andExpect(status().isOk());
		getAs("/invoices/" + first).andExpect(jsonPath("$.paymentStatus").value("unpaid"));
		getAs("/direct-debit-batches").andExpect(jsonPath("$.items[0].returnedCount").value(1));
	}

	@Test
	void aStatementIsImportedOnceAndReconciled() throws Exception {
		String account = account();
		String invoice = issuedInvoice(customer(), "100");
		String number = read(getAs("/invoices/" + invoice), "$.number");
		waitForDueItems(1);
		String content = StatementFile.of(IBAN, "1000.00")
			.movement("2026-12-10", "121.00", "TRANSF TURIA", number)
			.movement("2026-12-11", "-12.00", "COMISION", "")
			.movement("2026-12-11", "-12.00", "COMISION", "")
			.content();

		importStatement(account, content).andExpect(jsonPath("$.imported").value(3))
			.andExpect(jsonPath("$.skipped").value(0));
		importStatement(account, content).andExpect(jsonPath("$.imported").value(0))
			.andExpect(jsonPath("$.skipped").value(3));
		getAs("/bank-accounts/" + account).andExpect(jsonPath("$.balance.amount").value("1097.00"))
			.andExpect(jsonPath("$.pendingTransactions").value(3));
		importStatement(account, "hola").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("bank_statement.invalid"));

		List<String> ids = read(getAs("/bank-accounts/" + account + "/transactions?status=pending"), "$.items[*].id");
		String income = ids.get(2);
		var detail = getAs("/bank-transactions/" + income);
		detail.andExpect(jsonPath("$.suggestedDueItems[0].invoice.id").value(invoice));
		String due = read(detail, "$.suggestedDueItems[0].id");

		postAs("/bank-transactions/" + ids.get(0) + "/reconcile", "{\"dueItemIds\": [\"" + due + "\"]}")
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].code").value("reconciliation.item.invalid"));
		postAs("/bank-transactions/" + income + "/reconcile", "{\"dueItemIds\": [\"" + due + "\"]}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.transaction.status").value("reconciled"))
			.andExpect(jsonPath("$.matches[0].invoice.number").value(number));
		getAs("/invoices/" + invoice).andExpect(jsonPath("$.paymentStatus").value("paid"))
			.andExpect(jsonPath("$.payments[0].paidOn").value("2026-12-10"));

		postAs("/bank-transactions/" + income + "/undo", "").andExpect(status().isOk())
			.andExpect(jsonPath("$.transaction.status").value("pending"));
		getAs("/invoices/" + invoice).andExpect(jsonPath("$.paymentStatus").value("unpaid"));
		postAs("/bank-transactions/" + ids.get(0) + "/dismiss", "{\"note\": \"Comisión\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.transaction.note").value("Comisión"));
	}

	@Test
	void reconcilingABatchCollectsItAndUndoingReopensIt() throws Exception {
		String account = account();
		String customer = customer();
		String invoice = issuedInvoice(customer, "100");
		waitForDueItems(1);
		mandate(customer, "M-1");
		String due = read(getAs("/due-items"), "$.items[0].id");
		String batch = id(postAs("/direct-debit-batches", """
				{"bankAccountId": "%s", "chargeDate": "2099-01-15", "dueItemIds": ["%s"]}""".formatted(account, due)));
		importStatement(account,
				StatementFile.of(IBAN, "0.00").movement("2026-12-15", "121.00", "REMESA", "").content());
		String income = read(getAs("/bank-accounts/" + account + "/transactions"), "$.items[0].id");
		getAs("/bank-transactions/" + income).andExpect(jsonPath("$.suggestedBatches[0].id").value(batch))
			.andExpect(jsonPath("$.suggestedDueItems", hasSize(0)));

		postAs("/bank-transactions/" + income + "/reconcile", "{\"batchId\": \"" + batch + "\"}")
			.andExpect(status().isOk());
		getAs("/direct-debit-batches/" + batch).andExpect(jsonPath("$.status").value("settled"));
		postAs("/bank-transactions/" + income + "/undo", "").andExpect(status().isOk());
		getAs("/direct-debit-batches/" + batch).andExpect(jsonPath("$.status").value("open"));
		getAs("/invoices/" + invoice).andExpect(jsonPath("$.paymentStatus").value("unpaid"));
	}

	@Test
	void anotherTenantSeesNothing() throws Exception {
		String account = account();
		issuedInvoice(customer(), "100");
		waitForDueItems(1);
		getAsOther("/due-items?status=all").andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/bank-accounts").andExpect(jsonPath("$.items", hasSize(0)));
		getAsOther("/bank-accounts/" + account + "/transactions").andExpect(status().isNotFound());
	}

	private String account() throws Exception {
		return id(postAs("/bank-accounts", """
				{"name": "Cuenta principal", "iban": "%s", "creditorId": "DE98ZZZ09999999999",
				 "openingBalance": %s, "openingDate": "2026-01-01"}""".formatted(IBAN, money("1000")))
			.andExpect(status().isCreated()));
	}

	private ResultActions mandate(String customer, String reference) throws Exception {
		return postAs("/direct-debit-mandates", """
				{"companyId": "%s", "reference": "%s", "iban": "ES7921000813610123456789", "signedOn": "2026-01-02"}"""
			.formatted(customer, reference)).andExpect(status().isCreated());
	}

	private ResultActions importStatement(String account, String content) throws Exception {
		return postAs("/bank-accounts/" + account + "/statements",
				"{\"content\": \"" + content.replace("\r", "").replace("\n", "\\n") + "\"}");
	}

	private void waitForDueItems(int open) {
		await().atMost(Duration.ofSeconds(10))
			.untilAsserted(() -> getAs("/due-items").andExpect(jsonPath("$.items", hasSize(open))));
	}

	private static String payment(String amount) {
		return "{\"paidOn\": \"2026-12-20\", \"amount\": %s}".formatted(money(amount));
	}

}
