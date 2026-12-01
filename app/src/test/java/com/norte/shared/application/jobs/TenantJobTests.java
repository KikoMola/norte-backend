package com.norte.shared.application.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.norte.support.IntegrationTest;
import org.jobrunr.scheduling.JobRequestScheduler;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Paso 2.3: JobRunr procesa un trabajo de cada tenant y cada uno ve solo sus datos. */
@Import(TenantJobTests.ProbeConfig.class)
class TenantJobTests extends IntegrationTest {

	@Autowired
	JobRequestScheduler jobs;

	@Autowired
	ProbeHandler handler;

	@Test
	void eachJobRunsWithItsTenant() throws InterruptedException {
		handler.reset(2);

		jobs.enqueue(new Probe(TENANT_A));
		jobs.enqueue(new Probe(TENANT_B));

		assertThat(handler.await()).as("both jobs processed").isTrue();
		assertThat(handler.seen(TENANT_A)).containsExactly(TENANT_A);
		assertThat(handler.seen(TENANT_B)).containsExactly(TENANT_B);
	}

	public record Probe(UUID tenantId) implements TenantJobRequest {

		@Override
		public Class<ProbeHandler> getJobRequestHandler() {
			return ProbeHandler.class;
		}

	}

	public static class ProbeHandler extends TenantJobHandler<Probe> {

		private final JdbcTemplate jdbc;

		private final TransactionTemplate transactions;

		private final Map<UUID, List<UUID>> seen = new ConcurrentHashMap<>();

		private volatile CountDownLatch latch = new CountDownLatch(0);

		public ProbeHandler(JdbcTemplate jdbc, TransactionTemplate transactions) {
			this.jdbc = jdbc;
			this.transactions = transactions;
		}

		void reset(int expected) {
			seen.clear();
			latch = new CountDownLatch(expected);
		}

		boolean await() throws InterruptedException {
			return latch.await(30, TimeUnit.SECONDS);
		}

		List<UUID> seen(UUID tenantId) {
			return seen.get(tenantId);
		}

		/** Ajustes de empresa: una fila por tenant, con RLS. */
		@Override
		protected void handle(Probe probe) {
			seen.put(probe.tenantId(), transactions
				.execute(status -> jdbc.queryForList("select tenant_id from shared.company_settings", UUID.class)));
			latch.countDown();
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class ProbeConfig {

		@Bean
		ProbeHandler probeHandler(JdbcTemplate jdbc, TransactionTemplate transactions) {
			return new ProbeHandler(jdbc, transactions);
		}

	}

}
