/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.util.filter;

import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.IdList;
import org.citydb.cli.util.IdListHelper;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.io.reader.filter.FilterException;
import org.citydb.io.reader.options.FilterOptions;
import org.citydb.model.common.Matrix3x4;

import java.util.Objects;

public class FilterHelper {
    private final FilterOptions filterOptions;
    private final IdList idList;
    private Matrix3x4 affineTransform;

    private FilterHelper(FilterOptions filterOptions, IdList idList) {
        this.filterOptions = filterOptions != null ? filterOptions : new FilterOptions();
        this.idList = idList;
    }

    public static FilterHelper of(FilterOptions filterOptions, IdList idList) {
        return new FilterHelper(filterOptions, idList);
    }

    public FilterHelper setAffineTransform(Matrix3x4 affineTransform) {
        this.affineTransform = affineTransform;
        return this;
    }

    public Filter createFilter(DatabaseAdapter adapter) throws ExecutionException {
        Objects.requireNonNull(adapter, "The database adapter must not be null.");
        if (idList != null) {
            if (filterOptions.hasIds()) {
                idList.getIds().addAll(filterOptions.getIds());
            }

            filterOptions.setIds(IdListHelper.of(idList).readObjectIds());
            if (!filterOptions.hasIds()) {
                return Filter.REJECT_ALL;
            }
        }

        try {
            return Filter.of(filterOptions, affineTransform, adapter);
        } catch (FilterException e) {
            throw new ExecutionException("Failed to build the input filter.", e);
        }
    }
}
