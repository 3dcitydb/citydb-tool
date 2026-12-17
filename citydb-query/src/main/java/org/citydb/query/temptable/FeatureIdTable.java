/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.query.temptable;

import org.citydb.database.DatabaseException;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.util.TempTable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;

public class FeatureIdTable implements AutoCloseable {
    private static final String ID_COLUMN = "id";

    private final TempTable tempTable;
    private final String featureColumn;
    private final PreparedStatement stmt;
    private final int batchSize;
    private int batchCounter;
    private long size;

    private FeatureIdTable(TempTable tempTable, String featureColumn, DatabaseAdapter adapter) throws SQLException {
        this.tempTable = tempTable;
        this.featureColumn = featureColumn;
        batchSize = adapter.getSchemaAdapter().getDefaultBatchSize();
        stmt = tempTable.getConnection().prepareStatement("insert into " + tempTable.getQualifiedName() +
                " (" + ID_COLUMN + ") values (?)");
    }

    public static FeatureIdTable ofObjectIds(Connection connection, DatabaseAdapter adapter) throws DatabaseException, SQLException {
        return create(TempTable.DataType.STRING, "objectid", connection, adapter);
    }

    public static FeatureIdTable ofDatabaseIds(Connection connection, DatabaseAdapter adapter) throws DatabaseException, SQLException {
        return create(TempTable.DataType.LONG, "id", connection, adapter);
    }

    private static FeatureIdTable create(TempTable.DataType type, String featureColumn, Connection connection, DatabaseAdapter adapter) throws DatabaseException, SQLException {
        Objects.requireNonNull(connection, "The connection must not be null.");
        Objects.requireNonNull(adapter, "The database adapter must not be null.");

        TempTable tempTable = TempTable.builder(adapter)
                .column(ID_COLUMN, type)
                .index(ID_COLUMN)
                .create(connection);
        try {
            return new FeatureIdTable(tempTable, featureColumn, adapter);
        } catch (SQLException e) {
            try (tempTable) {
                throw e;
            }
        }
    }

    public long size() {
        return size;
    }

    public long countDistinct() throws SQLException {
        executeBatch();
        try (Statement stmt = tempTable.getConnection().createStatement();
             ResultSet rs = stmt.executeQuery("select count(distinct " + ID_COLUMN + ") from " +
                     tempTable.getQualifiedName())) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    public FeatureIdTable add(String objectId) throws SQLException {
        stmt.setString(1, objectId);
        addBatch();
        return this;
    }

    public FeatureIdTable add(long databaseId) throws SQLException {
        stmt.setLong(1, databaseId);
        addBatch();
        return this;
    }

    public TempTableFilter createFilter() throws SQLException {
        executeBatch();
        tempTable.analyze();
        return TempTableFilter.of(tempTable, ID_COLUMN, featureColumn);
    }

    private void addBatch() throws SQLException {
        stmt.addBatch();
        size++;
        if (++batchCounter == batchSize) {
            executeBatch();
        }
    }

    private void executeBatch() throws SQLException {
        if (batchCounter > 0) {
            stmt.executeBatch();
            batchCounter = 0;
        }
    }

    @Override
    public void close() throws SQLException {
        try (tempTable; stmt) {
        }
    }
}
