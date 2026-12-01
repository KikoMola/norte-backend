package com.norte.shared.application.users;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.norte.shared.application.CurrentUser;
import com.norte.shared.application.TenantContext;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Usuarios del tenant que han entrado alguna vez (paso 2.5): sirven para elegir el responsable de una oportunidad o una
 * actividad sin llamar a la API de administración de Keycloak. Cada usuario se apunta, o refresca su nombre, al pedir
 * {@code GET /me} y al guardar algo con él como responsable.
 */
@Service
public class TenantUsers {

	private final JdbcClient jdbc;

	private final Clock clock;

	TenantUsers(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** Apunta al usuario de la petición; sin usuario (proceso en segundo plano) no hace nada. */
	@Transactional
	public void touchCurrent() {
		TenantContext.currentUser().ifPresent(this::touch);
	}

	@Transactional
	public void touch(CurrentUser user) {
		String name = user.name() == null || user.name().isBlank() ? user.username() : user.name();
		jdbc.sql("""
				insert into shared.tenant_user (tenant_id, id, username, name, email, last_seen_at)
				values (?, ?, ?, ?, ?, ?)
				on conflict (tenant_id, id) do update
				  set username = excluded.username, name = excluded.name, email = excluded.email,
				      last_seen_at = excluded.last_seen_at""")
			.params(user.tenantId(), user.id(), user.username(), name, user.email(), Timestamp.from(clock.instant()))
			.update();
	}

	@Transactional(readOnly = true)
	public List<TenantUser> list() {
		return jdbc.sql("select id, username, name, email from shared.tenant_user order by lower(name), id")
			.query(TenantUser.class)
			.list();
	}

	@Transactional(readOnly = true)
	public Optional<TenantUser> find(String id) {
		return jdbc.sql("select id, username, name, email from shared.tenant_user where id = ?")
			.param(id)
			.query(TenantUser.class)
			.optional();
	}

	/** Nombre de cada usuario; los desconocidos no aparecen. */
	@Transactional(readOnly = true)
	public Map<String, String> names(Collection<String> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql("select id, username, name, email from shared.tenant_user where id in (:ids)")
			.param("ids", ids)
			.query(TenantUser.class)
			.list()
			.stream()
			.collect(Collectors.toMap(TenantUser::id, TenantUser::name));
	}

	/** Para los tests y el alta: apunta un usuario del tenant actual sin petición. */
	@Transactional
	public void touch(String id, String username, String name, String email) {
		touch(new CurrentUser(id, username, name, email, TenantContext.requireTenantId(), Set.of()));
	}

	public record TenantUser(String id, String username, String name, String email) {
	}

}
