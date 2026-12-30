/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.operation.exporter.util;

import org.citydb.operation.exporter.options.LodMode;
import org.citydb.operation.exporter.options.LodOptions;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class LodFilterTest {

    @Test
    void terrainIntersectionCurveDoesNotDefineMinimumOrMaximumLod() {
        assertEquals(List.of("3"), filter(LodMode.MAXIMUM, List.of(), List.of("2", "3"), List.of("3", "4")));
        assertEquals(List.of("2"), filter(LodMode.MINIMUM, List.of(), List.of("2", "3"), List.of("1")));
        assertEquals(List.of("4"), filter(LodMode.MAXIMUM, List.of(), List.of(), List.of("3", "4")));
        assertEquals(List.of("3"), filter(LodMode.MAXIMUM, List.of("3"), List.of("2"), List.of("3")));
    }

    private List<String> filter(LodMode mode, List<String> lods, List<String> availableLods, List<String> terrainIntersectionLods) {
        LodFilter filter = new LodFilter(new LodOptions()
                .setLods(new LinkedHashSet<>(lods))
                .setMode(mode));
        filter.setAvailableLods(availableLods, terrainIntersectionLods);
        return List.of("0", "1", "2", "3", "4").stream()
                .filter(filter::filter)
                .toList();
    }
}
