/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.util.filter;

import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.IdList;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.postgres.PostgresqlAdapter;
import org.citydb.io.reader.filter.Filter.Result;
import org.citydb.io.reader.options.FilterOptions;
import org.citydb.model.feature.Feature;
import org.citydb.model.feature.FeatureType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FilterHelperTest {
    private final DatabaseAdapter adapter = new PostgresqlAdapter();

    @TempDir
    private Path tempDir;

    @Test
    void acceptsAllWithoutOptions() throws Exception {
        assertSame(Filter.ACCEPT_ALL, FilterHelper.of(null, null).createFilter(adapter));
        assertSame(Filter.ACCEPT_ALL, FilterHelper.of(new FilterOptions(), null).createFilter(adapter));
    }

    @Test
    void rejectsAllForEmptyIdList() throws Exception {
        Path file = Files.createFile(tempDir.resolve("empty.txt"));
        assertSame(Filter.REJECT_ALL, FilterHelper.of(null, new IdList().setFile(file)).createFilter(adapter));
    }

    @Test
    void combinesIdsOfFilterOptionsAndIdList() throws Exception {
        Path file = Files.writeString(tempDir.resolve("ids.txt"), "B1\nB2\n");
        FilterOptions filterOptions = new FilterOptions().setIds(new HashSet<>(Set.of("B3")));
        IdList idList = new IdList().setIds(new HashSet<>(Set.of("B2"))).setFile(file);

        Filter filter = FilterHelper.of(filterOptions, idList).createFilter(adapter);
        for (String id : Set.of("B1", "B2", "B3")) {
            assertEquals(Result.ACCEPT, filter.test(building(id)), id);
        }

        assertEquals(Result.SKIP, filter.test(building("B4")));
        assertEquals(Result.SKIP, filter.test(building(null)));
    }

    @Test
    void usesIdsOfFilterOptionsWithoutIdList() throws Exception {
        FilterOptions filterOptions = new FilterOptions().setIds(new HashSet<>(Set.of("B1")));
        Filter filter = FilterHelper.of(filterOptions, null).createFilter(adapter);
        assertEquals(Result.ACCEPT, filter.test(building("B1")));
        assertEquals(Result.SKIP, filter.test(building("B2")));
    }

    @Test
    void rejectsInvalidIdList() {
        assertThrows(ExecutionException.class, () -> FilterHelper.of(null, new IdList()).createFilter(adapter));
        assertThrows(ExecutionException.class, () -> FilterHelper.of(null, new IdList()
                .setFile(tempDir.resolve("missing.txt"))).createFilter(adapter));
    }

    private Feature building(String objectId) {
        return Feature.of(FeatureType.BUILDING).setObjectId(objectId);
    }
}
