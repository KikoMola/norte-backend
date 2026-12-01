package com.norte.shared.infrastructure.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.norte.shared.application.TenantContext;
import com.norte.shared.application.TenantScoped;
import com.norte.support.IntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Paso 2.1: un oyente asíncrono procesa un evento de cada tenant y cada uno ve solo sus datos. Los eventos se publican
 * sin tenant en el hilo que publica, así que el único sitio del que el oyente puede sacarlo es el propio evento.
 */
@Import(TenantScopedListenerTests.ProbeConfig.class)
class TenantScopedListenerTests extends IntegrationTest {

	@Autowired
	ApplicationEventPublisher publisher;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	ProbeListener listener;

	@BeforeEach
	void reset() {
		listener.reset(2);
	}

	@Test
	void asyncListenerRunsWithTheTenantOfEachEvent() throws InterruptedException {
		assertThat(TenantContext.currentTenantId()).isEmpty();

		transactions.executeWithoutResult(status -> {
			publisher.publishEvent(new Probe(TENANT_A));
			publisher.publishEvent(new Probe(TENANT_B));
		});

		assertThat(listener.await()).as("both events handled").isTrue();
		String testThread = Thread.currentThread().getName();
		for (UUID tenant : List.of(TENANT_A, TENANT_B)) {
			Seen seen = listener.seen(tenant);
			assertThat(seen.thread()).isNotEqualTo(testThread);
			assertThat(seen.databaseTenant()).isEqualTo(tenant.toString());
			assertThat(seen.visibleTenants()).containsExactly(tenant);
			assertThat(seen.mdcTenant()).isEqualTo(tenant.toString());
		}
	}

	record Probe(UUID tenantId) implements TenantScoped {
	}

	record Seen(String thread, String databaseTenant, List<UUID> visibleTenants, String mdcTenant) {
	}

	static class ProbeListener {

		private final JdbcTemplate jdbc;

		private final Map<UUID, Seen> seen = new ConcurrentHashMap<>();

		private volatile CountDownLatch latch = new CountDownLatch(0);

		ProbeListener(JdbcTemplate jdbc) {
			this.jdbc = jdbc;
		}

		void reset(int expected) {
			seen.clear();
			latch = new CountDownLatch(expected);
		}

		/** Por método y no por campo: el oyente está envuelto en un proxy. */
		Seen seen(UUID tenantId) {
			return seen.get(tenantId);
		}

		boolean await() throws InterruptedException {
			return latch.await(10, TimeUnit.SECONDS);
		}

		/** Ajustes de empresa: una fila por tenant, con RLS. */
		@ApplicationModuleListener
		void on(Probe probe) {
			seen.put(probe.tenantId(),
					new Seen(Thread.currentThread().getName(),
							jdbc.queryForObject("select current_setting('app.tenant_id', true)", String.class),
							jdbc.queryForList("select tenant_id from shared.company_settings", UUID.class),
							MDC.get(TenantContext.MDC_TENANT)));
			latch.countDown();
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class ProbeConfig {

		@Bean
		ProbeListener probeListener(JdbcTemplate jdbc) {
			return new ProbeListener(jdbc);
		}

	}

}
