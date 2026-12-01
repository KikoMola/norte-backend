package com.norte.invoicing.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import com.jayway.jsonpath.JsonPath;
import com.norte.support.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;

/**
 * Paso 1.14: 50 emisiones simultáneas producen 50 números correlativos, sin huecos ni duplicados, y una sola cadena de
 * huellas sin bifurcaciones (ADR 0010).
 */
class InvoiceNumberingConcurrencyTests extends IntegrationTest {

	private static final int INVOICES = 50;

	@Test
	void fiftySimultaneousIssuesGiveFiftyCorrelativeNumbersAndOneChain() throws Exception {
		String customer = JsonPath.read(mvc.perform(post("/api/v1/companies").with(userOf(TENANT_A))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\": \"Cliente\", \"taxId\": \"B46000006\"}")).andReturn().getResponse().getContentAsString(),
				"$.id");
		String types = mvc.perform(get("/api/v1/settings/tax-types").with(userOf(TENANT_A)))
			.andReturn()
			.getResponse()
			.getContentAsString();
		String vat = ((List<String>) JsonPath.read(types, "$.items[?(@.name == 'IVA general')].id")).getFirst();
		var drafts = new ArrayList<String>();
		for (int i = 0; i < INVOICES; i++) {
			drafts.add(JsonPath.read(mvc.perform(post("/api/v1/invoices").with(userOf(TENANT_A))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"issueDate": "2026-11-30", "customerId": "%s", "lines": [{"description": "Servicio %d",
						 "quantity": "1", "unit": "unit", "unitPrice": {"amount": "%d", "currency": "EUR"},
						 "taxTypeId": "%s"}]}""".formatted(customer, i, 100 + i, vat)))
				.andReturn()
				.getResponse()
				.getContentAsString(), "$.id"));
		}

		var start = new CountDownLatch(1);
		List<Future<Integer>> statuses = new ArrayList<>();
		try (ExecutorService pool = Executors.newFixedThreadPool(INVOICES)) {
			for (String draft : drafts) {
				statuses.add(pool.submit(() -> {
					start.await();
					return mvc.perform(post("/api/v1/invoices/" + draft + "/issue").with(userOf(TENANT_A))
						.header("If-Match", "\"0\"")).andReturn().getResponse().getStatus();
				}));
			}
			start.countDown();
			for (Future<Integer> status : statuses) {
				assertThat(status.get()).isEqualTo(200);
			}
		}

		var db = database.asTenant(TENANT_A);
		List<Integer> numbers = db.queryForList(
				"select number from invoicing.invoice where status = 'issued' order by number", Integer.class);
		assertThat(numbers).containsExactlyElementsOf(IntStream.rangeClosed(1, INVOICES).boxed().toList());

		// La cadena es lineal: una sola factura empieza sin anterior y cada huella es la anterior de, como mucho, otra.
		Map<String, String> previousByHash = new HashMap<>();
		db.query("select hash, previous_hash from invoicing.invoice where status = 'issued'",
				row -> {
					previousByHash.put(row.getString("hash").strip(),
							row.getString("previous_hash") == null ? null : row.getString("previous_hash").strip());
				});
		assertThat(previousByHash.values().stream().filter(java.util.Objects::isNull).count()).isEqualTo(1);
		var previous = new HashSet<String>();
		previousByHash.values().stream().filter(java.util.Objects::nonNull).forEach(hash -> {
			assertThat(previous.add(hash)).as("dos facturas encadenan con %s", hash).isTrue();
			assertThat(previousByHash).containsKey(hash);
		});
		String last = db.queryForObject("select last_hash from invoicing.invoice_chain", String.class).strip();
		assertThat(previous).doesNotContain(last);
		assertThat(previousByHash).containsKey(last);
	}

}
