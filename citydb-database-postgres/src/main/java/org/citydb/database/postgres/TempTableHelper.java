/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.database.postgres;

import org.citydb.database.adapter.DatabaseAdapter;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public class TempTableHelper implements org.citydb.database.util.TempTableHelper {
    private final DatabaseAdapter adapter;

    TempTableHelper(DatabaseAdapter adapter) {
        this.adapter = adapter;
    }

    @Override
    public String getSchema() {
        return adapter.getConnectionDetails().getSchema();
    }

    @Override
    public String getInteger() {
        return "integer";
    }

    @Override
    public String getLong() {
        return "bigint";
    }

    @Override
    public String getDouble() {
        return "double precision";
    }

    @Override
    public String getNumeric() {
        return "numeric";
    }

    @Override
    public String getNumeric(int precision) {
        return getNumeric() + "(" + precision + ")";
    }

    @Override
    public String getNumeric(int precision, int scale) {
        return getNumeric() + "(" + precision + "," + scale + ")";
    }

    @Override
    public String getString() {
        return "text";
    }

    @Override
    public String getString(int size) {
        return "varchar(" + size + ")";
    }

    @Override
    public String getTimeStamp() {
        return "timestamp";
    }

    @Override
    public String getTimeStampWithTimeZone() {
        return "timestamp with time zone";
    }

    @Override
    public String getGeometry() {
        return "geometry(geometryz)";
    }

    @Override
    public String getCreateTempTable(String name, Map<String, String> columns) {
        return "create unlogged table " + getSchema() + "." + name + " (" +
                columns.entrySet().stream()
                        .map(e -> e.getKey() + " " + e.getValue())
                        .reduce((a, b) -> a + ", " + b)
                        .orElse("") +
                ")";
    }

    @Override
    public String getCreateTempTableIndex(String indexName, String tableName, List<String> columns,
                                          boolean ignoreNulls) {
        String sql = "create index " + indexName + " on " + getSchema() + "." + tableName +
                " (" + String.join(", ", columns) + ")";

        if (ignoreNulls) {
            sql += " where " + columns.stream()
                    .map(column -> column + " is not null")
                    .collect(Collectors.joining(" and "));
        }

        return sql;
    }

    @Override
    public String getAnalyzeTempTable(String name) {
        return "analyze " + getSchema() + "." + name;
    }

    @Override
    public String getDropTempTable(String name) {
        return "drop table " + getSchema() + "." + name;
    }
}
