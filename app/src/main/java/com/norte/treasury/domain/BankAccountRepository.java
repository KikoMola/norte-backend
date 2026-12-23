package com.norte.treasury.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Cuentas bancarias; RLS filtra por tenant. */
public interface BankAccountRepository extends JpaRepository<BankAccount, UUID> {

	@Query("select a from BankAccount a order by a.archived, lower(a.name), a.id")
	List<BankAccount> findAllOrdered();

	boolean existsByIbanAndIdNot(String iban, UUID id);

	/** Saldo y movimientos sin conciliar de cada cuenta que tiene alguno. */
	@Query("""
			select a.id as id,
			  coalesce(sum(case when t.issueDate >= a.openingDate then t.amount else 0 end), 0) as moved,
			  sum(case when t.status = 'pending' then 1 else 0 end) as pending
			from BankTransaction t join BankAccount a on a.id = t.bankAccountId
			group by a.id""")
	List<Figures> figures();

	interface Figures {

		UUID getId();

		BigDecimal getMoved();

		long getPending();

	}

}
