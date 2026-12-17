/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.util;

import org.citydb.cli.ExecutionException;
import org.citydb.cli.common.IdList;
import org.citydb.cli.common.IdType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class IdListHelperTest {
    @TempDir
    private Path tempDir;

    @Test
    void combinesGivenIdsWithFile() throws Exception {
        Path file = Files.writeString(tempDir.resolve("ids.csv"), "nr,gmlid\n1,B1\n2,B2\n3,B1\n");
        IdList idList = new IdList()
                .setIds(Set.of("B2", "B3"))
                .setFile(file)
                .setColumnName("gmlid");
        assertEquals(Set.of("B1", "B2", "B3"), IdListHelper.of(idList).readObjectIds());
    }

    @Test
    void acceptsEmptyFile() throws Exception {
        Path file = Files.createFile(tempDir.resolve("empty.txt"));
        assertTrue(IdListHelper.of(new IdList().setFile(file)).readObjectIds().isEmpty());
    }

    @Test
    void rejectsInvalidIdLists() {
        assertThrows(ExecutionException.class, () -> IdListHelper.of(new IdList()).readObjectIds());
        assertThrows(ExecutionException.class, () -> IdListHelper.of(new IdList()
                .setIds(Set.of("1"))
                .setType(IdType.DATABASE)).readObjectIds());
        assertThrows(ExecutionException.class, () -> IdListHelper.of(new IdList()
                .setFile(tempDir.resolve("missing.txt"))).readObjectIds());
    }
}
