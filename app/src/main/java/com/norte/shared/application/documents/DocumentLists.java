package com.norte.shared.application.documents;

import java.util.stream.Stream;

import com.norte.shared.application.search.SearchProvider;
import jakarta.persistence.criteria.Predicate;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

/** Orden y búsqueda de los listados de documentos (paso 3.3): por fecha, el más reciente primero. */
public final class DocumentLists {

	/** El mismo día, el último creado primero; el id desempata para que el cursor sea estable. */
	public static final Sort ORDER = Sort.by(Sort.Order.desc("issueDate"), Sort.Order.desc("createdAt"),
			Sort.Order.desc("id"));

	private DocumentLists() {
	}

	/** Los que contienen el texto en alguna de esas propiedades; sin texto, todos. */
	public static <T> Specification<T> containing(String query, String... properties) {
		if (query == null || query.isBlank()) {
			return Specification.unrestricted();
		}
		String like = SearchProvider.like(query);
		return (root, criteria, cb) -> cb.or(Stream.of(properties)
			.map(property -> cb.like(cb.lower(root.get(property)), like, '\\'))
			.toArray(Predicate[]::new));
	}

	/** Los que tienen ese valor; con {@code null}, todos. */
	public static <T> Specification<T> with(String property, Object value) {
		return value == null ? Specification.unrestricted()
				: (root, criteria, cb) -> cb.equal(root.get(property), value);
	}

}
