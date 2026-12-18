/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Stuttgart University of Applied Sciences <https://www.hft-stuttgart.de>
 */

package org.citydb.cli.visExporter;

import org.citydb.cli.common.IdList;
import org.citydb.config.SerializableConfig;
import org.citydb.query.Query;

import java.util.Optional;

@SerializableConfig(name = "visExportOptions")
public class VisExportOptions extends org.citydb.operation.exporter.ExportOptions {
    private Query query;
    private IdList idList;

    public Optional<Query> getQuery() {
        return Optional.ofNullable(query);
    }

    public VisExportOptions setQuery(Query query) {
        this.query = query;
        return this;
    }

    public Optional<IdList> getIdList() {
        return Optional.ofNullable(idList);
    }

    public VisExportOptions setIdList(IdList idList) {
        this.idList = idList;
        return this;
    }
}
