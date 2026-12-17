/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.util;

import org.citydb.cli.CliConstants;
import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.IdList;
import org.citydb.cli.common.IdType;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.query.temptable.FeatureIdTable;
import org.citydb.util.csv.IdListException;
import org.citydb.util.csv.IdListReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;

public class IdListHelper {
    private final Logger logger = LoggerFactory.getLogger(IdListHelper.class);
    private final IdList idList;

    private IdListHelper(IdList idList) {
        this.idList = idList;
    }

    public static IdListHelper of(IdList idList) {
        return new IdListHelper(idList);
    }

    public FeatureIdTable createIdTable(Connection connection, DatabaseAdapter adapter) throws ExecutionException {
        checkSource();

        FeatureIdTable idTable = null;
        try {
            idTable = idList.getType() == IdType.DATABASE
                    ? FeatureIdTable.ofDatabaseIds(connection, adapter)
                    : FeatureIdTable.ofObjectIds(connection, adapter);

            addIds(idTable);
            Path file = getFile();
            String firstId = file != null ? addIds(file, idTable) : null;

            logIds(idTable.countDistinct(), idTable.size(), file, firstId);
            return idTable;
        } catch (Exception e) {
            try (FeatureIdTable tableToClose = idTable) {
                throw new ExecutionException("Failed to load the ID list.", e);
            } catch (SQLException ex) {
                throw new ExecutionException("Failed to load the ID list.", e);
            }
        }
    }

    public Set<String> readObjectIds() throws ExecutionException {
        checkSource();
        if (idList.getType() != IdType.OBJECT_ID) {
            throw new ExecutionException("Features in input files can only be selected by objectId, " +
                    "not by database ID.");
        }

        Set<String> ids = new HashSet<>(idList.getIds());
        long size = ids.size();
        String firstId = null;

        Path file = getFile();
        if (file != null) {
            try (IdListReader reader = IdListReader.of(file, idList.toIdListOptions())) {
                while (reader.hasNext()) {
                    String id = reader.nextId();
                    ids.add(id);
                    size++;

                    if (firstId == null) {
                        firstId = id;
                    }
                }
            } catch (Exception e) {
                throw new ExecutionException("Failed to load the ID list.", e);
            }
        }

        logIds(ids.size(), size, file, firstId);
        return ids;
    }

    private void checkSource() throws ExecutionException {
        if (!idList.hasSource()) {
            throw new ExecutionException("The ID list must contain IDs or the path to an ID file.");
        }
    }

    private Path getFile() {
        return idList.getFile()
                .map(path -> CliConstants.WORKING_DIR.resolve(path).normalize())
                .orElse(null);
    }

    private void addIds(FeatureIdTable idTable) throws IdListException, SQLException {
        for (String id : idList.getIds()) {
            if (idList.getType() == IdType.DATABASE) {
                try {
                    idTable.add(Long.parseLong(id));
                } catch (NumberFormatException e) {
                    throw new IdListException("A database ID must be an integer but was '" + id + "'.");
                }
            } else {
                idTable.add(id);
            }
        }
    }

    private String addIds(Path file, FeatureIdTable idTable) throws IdListException, IOException, SQLException {
        String firstId = null;

        try (IdListReader reader = IdListReader.of(file, idList.toIdListOptions())) {
            while (reader.hasNext()) {
                String id;
                if (idList.getType() == IdType.DATABASE) {
                    long databaseId = reader.nextDatabaseId();
                    idTable.add(databaseId);
                    id = String.valueOf(databaseId);
                } else {
                    id = reader.nextId();
                    idTable.add(id);
                }

                if (firstId == null) {
                    firstId = id;
                }
            }
        }

        return firstId;
    }

    private void logIds(long count, long size, Path file, String firstId) {
        if (file != null) {
            logger.info("Processing only features matching the {} {} {} (column {}{}).", count,
                    idList.hasIds() ? "given ID(s), including those from" : "ID(s) from",
                    file.getFileName(),
                    idList.getColumnName()
                            .map(name -> "'" + name + "'")
                            .orElseGet(() -> String.valueOf(idList.getColumnNumber().orElse(1))),
                    firstId != null ? ", first ID: '" + firstId + "'" : "");
        } else {
            logger.info("Processing only features matching the {} given ID(s).", count);
        }

        if (count < size) {
            logger.debug("Ignoring {} duplicate ID(s).", size - count);
        }
    }
}
