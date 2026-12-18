/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.cli.visExporter;

import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.IdList;
import org.citydb.cli.util.IdListHelper;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.query.Query;
import org.citydb.query.builder.QueryBuildException;
import org.citydb.query.builder.sql.SqlBuildOptions;
import org.citydb.query.executor.LodPlanner;
import org.citydb.query.executor.QueryExecutor;
import org.citydb.query.lod.LodFilter;
import org.citydb.query.lod.LodPlan;
import org.citydb.query.temptable.FeatureIdTable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Counterpart of the regular export's {@code ExportQueryHelper} without
 * tiling: owns the connection the feature query runs on, the temporary table
 * of an ID list, which only that connection can see, and the LoD plan.
 */
class VisExportQueryHelper implements AutoCloseable {
    private final Logger logger = LoggerFactory.getLogger(VisExportQueryHelper.class);
    private final Query query;
    private final IdList idList;
    private final DatabaseAdapter adapter;
    private Connection connection;
    private FeatureIdTable idTable;
    private LodPlan lodPlan;
    private boolean closed;

    private VisExportQueryHelper(Query query, IdList idList, DatabaseAdapter adapter) {
        this.query = Query.of(query);
        this.idList = idList;
        this.adapter = adapter;
    }

    static VisExportQueryHelper of(Query query, IdList idList, DatabaseAdapter adapter) throws ExecutionException {
        VisExportQueryHelper queryHelper = new VisExportQueryHelper(query, idList, adapter);
        try {
            return queryHelper.createConnection()
                    .createIdTable()
                    .planLodFilter();
        } catch (Throwable e) {
            queryHelper.close();
            throw e;
        }
    }

    QueryExecutor getQueryExecutor(SqlBuildOptions options, Path tempDirectory) throws ExecutionException {
        if (closed) {
            throw new ExecutionException("The export query helper has already been closed.");
        }

        try {
            return QueryExecutor.builder(adapter)
                    .tempDirectory(tempDirectory)
                    .connection(connection)
                    .build(query, SqlBuildOptions.of(options).lodPlan(lodPlan));
        } catch (QueryBuildException e) {
            throw new ExecutionException("Failed to build database query.", e);
        }
    }

    private VisExportQueryHelper createConnection() throws ExecutionException {
        try {
            connection = adapter.getPool().getConnection(false);
            return this;
        } catch (SQLException e) {
            throw new ExecutionException("Failed to get a database connection.", e);
        }
    }

    private VisExportQueryHelper createIdTable() throws ExecutionException {
        if (idList != null) {
            idTable = IdListHelper.of(idList).createIdTable(connection, adapter);
            try {
                query.addTempTableFilter(idTable.createFilter());
            } catch (SQLException e) {
                throw new ExecutionException("Failed to create the ID list filter.", e);
            }
        }

        return this;
    }

    private VisExportQueryHelper planLodFilter() throws ExecutionException {
        LodFilter lodFilter = query.getLodFilter().orElse(null);
        if (lodFilter != null) {
            try {
                lodPlan = LodPlanner.defaults()
                        .plan(lodFilter, adapter, connection)
                        .orElse(LodPlan.empty());
                logger.debug("Searching features with matching LoDs: {}.", lodPlan);
            } catch (SQLException e) {
                throw new ExecutionException("Failed to plan the LoD filter.", e);
            }
        }

        return this;
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            if (idTable != null) {
                try {
                    idTable.close();
                } catch (SQLException e) {
                    logger.warn("Failed to drop the temporary table of the ID list.", e);
                }
            }

            if (connection != null) {
                try (Connection connection = this.connection) {
                    connection.rollback();
                } catch (SQLException e) {
                    logger.warn("Failed to release the database connection.", e);
                }
            }
        }
    }
}
