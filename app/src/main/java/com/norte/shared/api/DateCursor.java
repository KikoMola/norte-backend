package com.norte.shared.api;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.UUID;

import com.norte.contract.model.PageInfoDto;
import com.norte.shared.api.problem.InvalidParameterException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.data.domain.KeysetScrollPosition;
import org.springframework.data.domain.ScrollPosition;
import org.springframework.data.domain.Window;

/**
 * Cursor de los listados de documentos (pasos 1.15 y 3.1), que van por fecha, alta e id: esos tres valores de la última
 * fila, en JSON y Base64 URL-safe. El cliente no lo interpreta.
 * @param dateProperty propiedad de la entidad con la fecha del documento
 */
public record DateCursor(String dateProperty) {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	public PageInfoDto pageInfo(Window<?> window) {
		var pageInfo = new PageInfoDto(window.hasNext());
		if (window.hasNext() && !window.isEmpty()) {
			pageInfo.setNextCursor(encode((KeysetScrollPosition) window.positionAt(window.size() - 1)));
		}
		return pageInfo;
	}

	String encode(KeysetScrollPosition position) {
		var payload = new LinkedHashMap<String, Object>();
		payload.put("d", String.valueOf(position.getKeys().get(dateProperty)));
		payload.put("c", String.valueOf(position.getKeys().get("createdAt")));
		payload.put("id", String.valueOf(position.getKeys().get("id")));
		return Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(payload));
	}

	/** Sin cursor, primera página. Un cursor manipulado es un 400. */
	public ScrollPosition decode(String cursor) {
		if (cursor == null || cursor.isBlank()) {
			return ScrollPosition.keyset();
		}
		try {
			JsonNode node = JSON.readTree(Base64.getUrlDecoder().decode(cursor));
			var keys = new LinkedHashMap<String, Object>();
			keys.put(dateProperty, LocalDate.parse(node.path("d").asString()));
			keys.put("createdAt", Instant.parse(node.path("c").asString()));
			keys.put("id", UUID.fromString(node.path("id").asString()));
			return ScrollPosition.forward(keys);
		}
		catch (IllegalArgumentException | JacksonException | DateTimeParseException ex) {
			throw new InvalidParameterException("El cursor no es válido para esta consulta.");
		}
	}

}
