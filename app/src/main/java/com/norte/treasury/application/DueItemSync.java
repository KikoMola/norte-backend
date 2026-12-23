package com.norte.treasury.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import com.norte.invoicing.IssuedInvoices;
import com.norte.purchasing.SupplierInvoices;
import com.norte.shared.application.TenantContext;
import com.norte.shared.application.documents.PostedInvoices;
import com.norte.shared.application.documents.PostedInvoices.PostedInvoice;
import com.norte.shared.domain.Money;
import com.norte.shared.domain.payment.DueSchedule;
import com.norte.shared.domain.payment.PaymentTerms.Due;
import com.norte.treasury.domain.Direction;
import com.norte.treasury.domain.DueItem;
import jakarta.persistence.EntityManager;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Copia los vencimientos de una factura a la tesorería (paso 4.3). Se puede repetir: deja siempre lo que dice la factura.
 * Lo llaman los oyentes de eventos y, para que quien acaba de cobrar lo vea ya, las propias acciones de tesorería.
 */
@Service
public class DueItemSync {

	private static final String UPSERT = """
			insert into treasury.due_item (tenant_id, id, direction, source_id, position, document_number, party_id,
			  party_name, due_date, amount, settled, means, created_at)
			values (:tenant, :id, :direction, :source, :position, :number, :party, :partyName, :dueDate, :amount, :settled,
			  :means, :now)
			on conflict (tenant_id, direction, source_id, position)
			do update set settled = excluded.settled, means = excluded.means""";

	private static final String CLEAR = """
			delete from treasury.due_item where direction = :direction and source_id = :source""";

	private final IssuedInvoices issued;

	private final SupplierInvoices received;

	private final JdbcClient jdbc;

	private final EntityManager entities;

	private final Clock clock;

	DueItemSync(IssuedInvoices issued, SupplierInvoices received, JdbcClient jdbc, EntityManager entities, Clock clock) {
		this.issued = issued;
		this.received = received;
		this.jdbc = jdbc;
		this.entities = entities;
		this.clock = clock;
	}

	PostedInvoices source(Direction direction) {
		return direction == Direction.RECEIVABLE ? issued : received;
	}

	@Transactional
	public void sync(Direction direction, UUID sourceId) {
		Optional<PostedInvoice> found = source(direction).find(sourceId);
		if (found.isEmpty()) {
			// Anulada: ya no se debe nada.
			jdbc.sql(CLEAR).param("direction", direction.code()).param("source", sourceId).update();
			return;
		}
		PostedInvoice invoice = found.get();
		DueSchedule schedule = invoice.schedule();
		OffsetDateTime now = clock.instant().atOffset(ZoneOffset.UTC);
		for (int i = 0; i < schedule.dues().size(); i++) {
			Due due = schedule.dues().get(i);
			if (!due.amount().isPositive()) {
				continue;
			}
			jdbc.sql(UPSERT)
				.param("tenant", TenantContext.requireTenantId())
				.param("id", UUID.randomUUID())
				.param("direction", direction.code())
				.param("source", sourceId)
				.param("position", i)
				.param("number", invoice.externalNumber())
				.param("party", invoice.partyId())
				.param("partyName", invoice.partyName())
				.param("dueDate", due.date())
				.param("amount", due.amount().amount())
				.param("settled", schedule.paidOf(i).amount())
				.param("means", invoice.means().code())
				.param("now", now)
				.update();
		}
	}

	/** Registra un cobro o un pago en la factura y actualiza sus vencimientos. */
	@Transactional
	public UUID settle(DueItem item, LocalDate date, Money amount, UUID paymentMethodId, String note) {
		UUID settlement = source(item.direction()).settle(item.sourceId(), date, amount, paymentMethodId, note);
		refresh(item.direction(), item.sourceId());
		return settlement;
	}

	@Transactional
	public void unsettle(Direction direction, UUID sourceId, UUID settlementId) {
		source(direction).unsettle(sourceId, settlementId);
		refresh(direction, sourceId);
	}

	/** Escribe por SQL: lo que ya estuviera leído en esta sesión se vuelve a leer. */
	private void refresh(Direction direction, UUID sourceId) {
		entities.flush();
		sync(direction, sourceId);
		entities
			.createQuery("select d from DueItem d where d.direction = :direction and d.sourceId = :source", DueItem.class)
			.setParameter("direction", direction.code())
			.setParameter("source", sourceId)
			.getResultList()
			.forEach(entities::refresh);
	}

}
