/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.database.util;

import java.util.List;
import java.util.Map;

public interface TempTableHelper {
    String getSchema();

    String getInteger();

    String getLong();

    String getDouble();

    String getNumeric();

    String getNumeric(int precision);

    String getNumeric(int precision, int scale);

    String getString();

    String getString(int size);

    String getTimeStamp();

    String getTimeStampWithTimeZone();

    String getGeometry();

    String getCreateTempTable(String name, Map<String, String> columns);

    String getCreateTempTableIndex(String indexName, String tableName, List<String> columns, boolean ignoreNulls);

    String getAnalyzeTempTable(String name);

    String getDropTempTable(String name);
}
