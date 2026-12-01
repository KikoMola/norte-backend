package com.norte.shared.infrastructure.events;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Reintentos de eventos (paso 2.2). Spring Modulith guarda cada evento con sus oyentes en {@code event_publication}
 * antes de entregarlo; si un oyente falla, la publicación queda como fallida y aquí se vuelve a entregar con espera
 * exponencial (1, 2, 4, 8… minutos) hasta {@link #MAX_ATTEMPTS} intentos. Las que se quedan colgadas a medio procesar
 * las marca como fallidas el monitor de Modulith ({@code spring.modulith.events.staleness}).
 *
 * <p>Las que agotan los intentos se quedan en la tabla como fallidas para revisarlas a mano: no se pierden.
 */
@Component
class EventRetries {

	private static final Logger log = LoggerFactory.getLogger(EventRetries.class);

	static final int MAX_ATTEMPTS = 6;

	static final Duration BASE_DELAY = Duration.ofMinutes(1);

	private final FailedEventPublications failed;

	private final Clock clock;

	EventRetries(FailedEventPublications failed, Clock clock) {
		this.failed = failed;
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
	void retryFailed() {
		retryFailed(clock.instant());
	}

	/** Reentrega las publicaciones fallidas a las que ya les toca, según sus intentos. */
	void retryFailed(Instant now) {
		failed.resubmit(ResubmissionOptions.defaults().withFilter(publication -> isDue(publication, now)));
	}

	static boolean isDue(EventPublication publication, Instant now) {
		int attempts = publication.getCompletionAttempts();
		if (attempts >= MAX_ATTEMPTS) {
			log.warn("Event publication {} for {} gave up after {} attempts", publication.getIdentifier(),
					publication.getEvent().getClass().getSimpleName(), attempts);
			return false;
		}
		Duration delay = BASE_DELAY.multipliedBy(1L << Math.max(0, attempts - 1));
		return !publication.getLastPublicationDate().plus(delay).isAfter(now);
	}

}
