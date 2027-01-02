/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.query.filter.encoding;

import org.citydb.query.filter.Filter;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Empty geometries are rejected as literals in CQL2 Text and CQL2 JSON.
 */
class EmptyGeometryLiteralTest {

    @ParameterizedTest
    @ValueSource(strings = {"POINT", "LINESTRING", "POLYGON", "MULTIPOINT", "MULTILINESTRING", "MULTIPOLYGON",
            "GEOMETRYCOLLECTION"})
    void rejectsEmptyText(String type) {
        assertThrows(FilterParseException.class, () -> Filter.ofText("s_intersects(geometry, " + type + " EMPTY)"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"type\": \"Point\", \"coordinates\": []}",
            "{\"type\": \"LineString\", \"coordinates\": []}",
            "{\"type\": \"LineString\"}",
            "{\"type\": \"Polygon\", \"coordinates\": []}",
            "{\"type\": \"Polygon\", \"coordinates\": [[]]}",
            "{\"type\": \"Polygon\", \"coordinates\": [[[0, 0], [1, 0], [1, 1], [0, 0]], []]}",
            "{\"type\": \"MultiPoint\", \"coordinates\": []}",
            "{\"type\": \"MultiLineString\", \"coordinates\": [[]]}",
            "{\"type\": \"MultiPolygon\", \"coordinates\": [[[]]]}",
            "{\"type\": \"GeometryCollection\", \"geometries\": []}",
            "{\"type\": \"GeometryCollection\", \"geometries\": [{\"type\": \"LineString\", \"coordinates\": []}]}"})
    void rejectsEmptyJson(String geometry) {
        assertThrows(FilterParseException.class, () -> Filter.ofJSON(
                "{\"op\": \"s_intersects\", \"args\": [{\"property\": \"geometry\"}, " + geometry + "]}"));
    }
}
