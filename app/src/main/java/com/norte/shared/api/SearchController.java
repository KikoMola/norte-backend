package com.norte.shared.api;

import java.util.Comparator;
import java.util.List;

import com.norte.contract.api.SearchApi;
import com.norte.contract.model.SearchHitDto;
import com.norte.contract.model.SearchKindDto;
import com.norte.contract.model.SearchResultsDto;
import com.norte.shared.api.security.RequiresPermission;
import com.norte.shared.application.AccessService;
import com.norte.shared.application.search.SearchProvider;
import com.norte.shared.domain.access.Permission;
import com.norte.shared.domain.access.TenantAccess;

import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RestController;

/** Búsqueda global de la paleta de comandos (paso 2.8): reúne lo que aporta cada módulo que el usuario puede ver. */
@RestController
class SearchController implements SearchApi {

	private final List<SearchProvider> providers;

	private final AccessService access;

	SearchController(List<SearchProvider> providers, AccessService access) {
		this.providers = providers.stream().sorted(Comparator.comparingInt(SearchProvider::order)).toList();
		this.access = access;
	}

	@Override
	@RequiresPermission(Permission.COMPANY_READ)
	@Transactional(readOnly = true)
	public ResponseEntity<SearchResultsDto> search(String q, Integer limit) {
		TenantAccess current = access.current();
		int perKind = limit == null ? 5 : limit;
		List<SearchHitDto> items = providers.stream()
			.filter(provider -> provider.available(current))
			.flatMap(provider -> provider.search(q, perKind).stream())
			.map(SearchController::toDto)
			.toList();
		return ResponseEntity.ok(new SearchResultsDto(items));
	}

	private static SearchHitDto toDto(SearchProvider.Hit hit) {
		var dto = new SearchHitDto(SearchKindDto.fromValue(hit.kind()), hit.id(), hit.title());
		dto.setDetail(hit.detail());
		dto.setCompanyId(hit.companyId());
		return dto;
	}

}
