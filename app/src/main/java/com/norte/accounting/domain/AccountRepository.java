package com.norte.accounting.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Cuentas contables; RLS filtra por tenant. */
public interface AccountRepository extends JpaRepository<Account, UUID> {

	List<Account> findAllByOrderByCode();

	boolean existsByCode(String code);

	List<Account> findByCodeIn(Collection<String> codes);

}
