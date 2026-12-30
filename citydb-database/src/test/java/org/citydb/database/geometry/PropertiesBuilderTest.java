/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.database.geometry;

import org.citydb.model.geometry.Coordinate;
import org.citydb.model.geometry.LinearRing;
import org.citydb.model.geometry.MultiSurface;
import org.citydb.model.geometry.Polygon;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PropertiesBuilderTest {
    private final PropertiesBuilder builder = new PropertiesBuilder();

    @Test
    void marksReversedPolygonsOnlyAsChildren() {
        ObjectNode child = (ObjectNode) builder.buildProperties(MultiSurface.of(List.of(reversedPolygon())))
                .path(Properties.JSON_KEY_CHILDREN).get(0);
        assertTrue(child.path(Properties.JSON_KEY_IS_REVERSED).asBoolean(false));

        // The JSON schema does not allow the property for the geometry itself.
        assertFalse(builder.buildProperties(reversedPolygon()).has(Properties.JSON_KEY_IS_REVERSED));
    }

    private Polygon reversedPolygon() {
        return Polygon.of(LinearRing.of(List.of(Coordinate.of(0, 0, 0), Coordinate.of(1, 0, 0), Coordinate.of(1, 1, 0),
                Coordinate.of(0, 0, 0))), (List<LinearRing>) null, true);
    }
}
