/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.database.util;

import org.citydb.core.function.CheckedConsumer;
import tools.jackson.databind.node.ObjectNode;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public abstract class DeleteHelper implements AutoCloseable {
    protected final Connection connection;

    protected DeleteHelper(Connection connection) {
        this.connection = connection;
    }

    public abstract void deleteFeatures(Collection<Long> ids, CheckedConsumer<Long, SQLException> consumer) throws SQLException;

    public abstract void terminateFeatures(Collection<Long> ids, ObjectNode metadata, CheckedConsumer<Long, SQLException> consumer) throws SQLException;

    public void deleteFeatures(Collection<Long> ids) throws SQLException {
        deleteFeatures(ids, null);
    }

    public void terminateFeatures(Collection<Long> ids, ObjectNode metadata) throws SQLException {
        terminateFeatures(ids, metadata, null);
    }

    public boolean deleteFeature(long id) throws SQLException {
        AtomicBoolean deleted = new AtomicBoolean();
        deleteFeatures(List.of(id), deletedId -> deleted.set(true));
        return deleted.get();
    }

    public boolean terminateFeature(long id, ObjectNode metadata) throws SQLException {
        AtomicBoolean terminated = new AtomicBoolean();
        terminateFeatures(List.of(id), metadata, terminatedId -> terminated.set(true));
        return terminated.get();
    }

    @Override
    public abstract void close() throws SQLException;
}
