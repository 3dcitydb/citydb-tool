/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.database.postgres;

import org.citydb.core.function.CheckedConsumer;
import org.citydb.core.json.Json;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.util.SqlHelper;
import tools.jackson.databind.node.ObjectNode;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;

public class DeleteHelper extends org.citydb.database.util.DeleteHelper {
    private final SqlHelper helper;
    private final String schema;
    private PreparedStatement deleteFeatureStmt;
    private PreparedStatement terminateFeatureStmt;

    DeleteHelper(Connection connection, DatabaseAdapter adapter) {
        super(connection);
        helper = adapter.getSchemaAdapter().getSqlHelper();
        schema = adapter.getConnectionDetails().getSchema();
    }

    @Override
    public void deleteFeatures(Collection<Long> ids, CheckedConsumer<Long, SQLException> consumer) throws SQLException {
        if (deleteFeatureStmt == null) {
            deleteFeatureStmt = connection.prepareStatement("select * from citydb_pkg.delete_feature(?, ?)");
        }

        helper.setLongArrayOrNull(deleteFeatureStmt, 1, ids);
        deleteFeatureStmt.setString(2, schema);

        readIds(deleteFeatureStmt, consumer);
    }

    @Override
    public void terminateFeatures(Collection<Long> ids, ObjectNode metadata, CheckedConsumer<Long, SQLException> consumer) throws SQLException {
        if (terminateFeatureStmt == null) {
            terminateFeatureStmt = connection.prepareStatement("select * from citydb_pkg.terminate_feature(?, ?, ?)");
        }

        helper.setLongArrayOrNull(terminateFeatureStmt, 1, ids);
        terminateFeatureStmt.setString(2, schema);
        helper.setJsonOrNull(terminateFeatureStmt, 3, Json.write(metadata));

        readIds(terminateFeatureStmt, consumer);
    }

    private void readIds(PreparedStatement stmt, CheckedConsumer<Long, SQLException> consumer) throws SQLException {
        try (ResultSet rs = stmt.executeQuery()) {
            if (consumer != null) {
                while (rs.next()) {
                    long id = rs.getLong(1);
                    if (!rs.wasNull()) {
                        consumer.accept(id);
                    }
                }
            }
        }
    }

    @Override
    public void close() throws SQLException {
        try (PreparedStatement deleteFeatureStmt = this.deleteFeatureStmt;
             PreparedStatement terminateFeatureStmt = this.terminateFeatureStmt) {
        }
    }
}
