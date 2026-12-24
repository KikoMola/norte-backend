package com.norte.shared.api;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.norte.contract.api.SearchApi;
import com.norte.contract.model.DocumentHitDto;
import com.norte.contract.model.DocumentHitKindDto;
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

	/** Las clases que van en `documents`; el resto, en `items`. */
	private static final Set<String> DOCUMENT_KINDS = Stream.of(DocumentHitKindDto.values())
		.map(DocumentHitKindDto::getValue)
		.collect(Collectors.toUnmodifiableSet());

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
		var hits = providers.stream()
			.filter(provider -> provider.available(current))
			.flatMap(provider -> provider.search(q, perKind).stream())
			.collect(Collectors.partitioningBy(hit -> DOCUMENT_KINDS.contains(hit.kind())));
		var results = new SearchResultsDto(hits.get(false).stream().map(SearchController::toDto).toList());
		results.setDocuments(hits.get(true).stream().map(SearchController::toDocument).toList());
		return ResponseEntity.ok(results);
	}

	private static DocumentHitDto toDocument(SearchProvider.Hit hit) {
		var dto = new DocumentHitDto(DocumentHitKindDto.fromValue(hit.kind()), hit.id(), hit.title());
		dto.setDetail(hit.detail());
		return dto;
	}

	private static SearchHitDto toDto(SearchProvider.Hit hit) {
		var dto = new SearchHitDto(SearchKindDto.fromValue(hit.kind()), hit.id(), hit.title());
		dto.setDetail(hit.detail());
		dto.setCompanyId(hit.companyId());
		return dto;
	}

}
