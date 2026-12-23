package com.norte.treasury.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.norte.shared.domain.Iban;
import com.norte.shared.domain.Money;
import com.norte.treasury.domain.CreditorId;

/** Fichero de una remesa para el banco (paso 4.4). Lo implementa la infraestructura. */
public interface DirectDebitFile {

	byte[] write(Batch batch);

	/** @param messageId el número de la remesa */
	record Batch(String messageId, Instant createdAt, LocalDate chargeDate, String creditorName, CreditorId creditorId,
			Iban creditorIban, String creditorBic, List<Debit> debits) {
	}

	record Debit(String endToEndId, Money amount, String mandateReference, LocalDate mandateSignedOn, String debtorName,
			Iban debtorIban, String concept) {
	}

}
