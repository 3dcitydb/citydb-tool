module org.citydb.database.postgres {
    requires org.postgresql.jdbc;
    requires transitive org.citydb.database;

    exports org.citydb.database.postgres;

    provides org.citydb.database.adapter.DatabaseAdapter with org.citydb.database.postgres.PostgresqlAdapter;
}