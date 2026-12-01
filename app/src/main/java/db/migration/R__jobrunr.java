package db.migration;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.jobrunr.configuration.JobRunr;
import org.jobrunr.storage.sql.common.DatabaseCreator;
import org.jobrunr.storage.sql.postgres.PostgresStorageProvider;
import org.jobrunr.utils.JarUtils;

import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Tablas de JobRunr (paso 2.3), creadas con sus propios scripts y con el usuario dueño, porque la aplicación no puede
 * hacer DDL (paso 0.14). Es repetible y su checksum es la versión de JobRunr: al subir de versión se vuelve a ejecutar y
 * aplica solo los scripts nuevos (JobRunr apunta los aplicados en {@code jobrunr_migrations}).
 *
 * <p>Son tablas de infraestructura, sin {@code tenant_id} ni RLS, como {@code event_publication}: lo que pertenece a un
 * tenant lleva su id dentro del trabajo (ver {@code TenantJobHandler}).
 */
public class R__jobrunr extends BaseJavaMigration {

	private static final String JOBRUNR_RELATIONS = """
			select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
			where n.nspname = current_schema() and c.relname like 'jobrunr%' and c.relkind in ('r', 'v')
			""";

	@Override
	public Integer getChecksum() {
		return JarUtils.getVersion(JobRunr.class).hashCode();
	}

	/** JobRunr confirma cada script por su cuenta. */
	@Override
	public boolean canExecuteInTransaction() {
		return false;
	}

	@Override
	public void migrate(Context context) throws SQLException {
		Connection connection = context.getConnection();
		new DatabaseCreator(new SingleConnectionDataSource(connection, true), PostgresStorageProvider.class)
			.runMigrations();
		grantToApplication(connection);
	}

	private static void grantToApplication(Connection connection) throws SQLException {
		List<String> relations = new ArrayList<>();
		try (Statement statement = connection.createStatement();
				ResultSet rows = statement.executeQuery(JOBRUNR_RELATIONS)) {
			while (rows.next()) {
				relations.add(rows.getString(1));
			}
		}
		try (Statement statement = connection.createStatement()) {
			for (String relation : relations) {
				statement.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON " + relation + " TO norte_app");
			}
		}
	}

}
