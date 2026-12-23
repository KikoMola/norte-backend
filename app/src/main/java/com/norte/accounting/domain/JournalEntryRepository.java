package com.norte.accounting.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

/** Asientos; RLS filtra por tenant. */
public interface JournalEntryRepository
		extends JpaRepository<JournalEntry, UUID>, JpaSpecificationExecutor<JournalEntry> {

	/** Los automáticos de una factura y sus cobros que nadie ha anulado. */
	@Query("""
			select e from JournalEntry e
			where e.kind = 'automatic' and e.sourceKind = :kind and e.sourceId = :sourceId
			  and not exists (select r from JournalEntry r where r.reversesId = e.id)""")
	List<JournalEntry> findStanding(String kind, UUID sourceId);

	/** Si esa factura, cobro o pago ya se contabilizó alguna vez. */
	@Query("""
			select count(e) > 0 from JournalEntry e
			where e.kind = 'automatic' and e.sourceKind = :kind and e.sourceId = :sourceId
			  and ((:settlementId is null and e.settlementId is null) or e.settlementId = :settlementId)""")
	boolean existsFor(String kind, UUID sourceId, UUID settlementId);

	/** Los que anulan alguno de esos. */
	@Query("select e from JournalEntry e where e.reversesId in :ids")
	List<JournalEntry> findReversalsOf(Collection<UUID> ids);

	boolean existsByReversesId(UUID id);

}
