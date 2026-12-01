package com.norte.crm.domain;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Etapa del embudo de un tenant (paso 2.5), con la probabilidad que toman las oportunidades al entrar en ella. */
@Entity
@Table(schema = "crm", name = "opportunity_stage")
public class OpportunityStage {

	public static final int NAME_MAX_LENGTH = 60;

	public static final int MAX_STAGES = 12;

	@Id
	private UUID id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private UUID tenantId;

	@Column(nullable = false, length = NAME_MAX_LENGTH)
	private String name;

	@Column(nullable = false)
	private int probability;

	@Column(nullable = false)
	private int position;

	protected OpportunityStage() {
	}

	public static OpportunityStage create(UUID tenantId, String name, int probability, int position) {
		var stage = new OpportunityStage();
		stage.id = UUID.randomUUID();
		stage.tenantId = Objects.requireNonNull(tenantId, "tenantId");
		stage.change(name, probability, position);
		return stage;
	}

	public void change(String name, int probability, int position) {
		if (probability < 0 || probability > 100) {
			throw new IllegalArgumentException("Probability out of range");
		}
		this.name = Objects.requireNonNull(name, "name");
		this.probability = probability;
		this.position = position;
	}

	public UUID id() {
		return id;
	}

	public String name() {
		return name;
	}

	public int probability() {
		return probability;
	}

	public int position() {
		return position;
	}

}
