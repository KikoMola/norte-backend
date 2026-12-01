package com.norte.shared.infrastructure.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.norte.shared.application.TenantScoped;
import com.norte.support.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.transaction.support.TransactionTemplate;

/** Paso 2.2: el evento queda guardado si el oyente falla y se entrega en el reintento. */
@Import(EventRetriesTests.FlakyConfig.class)
class EventRetriesTests extends IntegrationTest {

	@Autowired
	ApplicationEventPublisher publisher;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	EventRetries retries;

	@Autowired
	FlakyListener listener;

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void failedPublicationIsKeptAndDeliveredOnRetry() throws InterruptedException {
		UUID id = UUID.randomUUID();
		transactions.executeWithoutResult(status -> publisher.publishEvent(new Flaky(TENANT_A, id)));

		awaitStatus(id, "FAILED");
		assertThat(listener.calls()).isEqualTo(1);

		retries.retryFailed(Instant.now().plus(Duration.ofMinutes(1)));

		awaitStatus(id, null);
		assertThat(listener.calls()).isEqualTo(2);
	}

	/** {@code null}: completada, y por tanto borrada del registro. */
	private void awaitStatus(UUID id, String expected) throws InterruptedException {
		String status = "?";
		for (int i = 0; i < 100; i++) {
			status = jdbc.queryForList("select status from event_publication where serialized_event like ?",
					String.class, "%" + id + "%")
				.stream()
				.findFirst()
				.orElse(null);
			if (java.util.Objects.equals(status, expected)) {
				return;
			}
			Thread.sleep(100);
		}
		assertThat(status).as("publication status").isEqualTo(expected);
	}

	record Flaky(UUID tenantId, UUID id) implements TenantScoped {
	}

	static class FlakyListener {

		private final AtomicInteger calls = new AtomicInteger();

		int calls() {
			return calls.get();
		}

		@ApplicationModuleListener
		void on(Flaky event) {
			if (calls.incrementAndGet() == 1) {
				throw new IllegalStateException("first delivery fails on purpose");
			}
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class FlakyConfig {

		@Bean
		FlakyListener flakyListener() {
			return new FlakyListener();
		}

	}

}
