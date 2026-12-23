package com.norte.sales.domain;

import java.util.UUID;

import com.norte.shared.domain.pricing.DocumentLine;
import com.norte.shared.domain.pricing.LineData;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Línea de un presupuesto. */
@Entity
@Table(schema = "sales", name = "quote_line")
public class QuoteLine extends DocumentLine {

	protected QuoteLine() {
	}

	QuoteLine(UUID tenantId, int position, LineData data) {
		super(tenantId, position, data);
	}

}
