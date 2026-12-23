package com.norte.crm.application;

import java.util.UUID;

import com.norte.crm.Opportunities;
import com.norte.crm.domain.OpportunityRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link Opportunities} sobre las del tenant. */
@Service
class OpportunityDirectory implements Opportunities {

	private final OpportunityRepository opportunities;

	OpportunityDirectory(OpportunityRepository opportunities) {
		this.opportunities = opportunities;
	}

	@Override
	@Transactional(readOnly = true)
	public boolean exists(UUID opportunityId) {
		return opportunities.existsById(opportunityId);
	}

}
