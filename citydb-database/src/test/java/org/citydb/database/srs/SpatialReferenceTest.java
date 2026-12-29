/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.database.srs;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpatialReferenceTest {

    @Test
    void detectsGeographicReferenceSystems() {
        assertTrue(isGeographic(4326, SpatialReferenceType.GEOGRAPHIC_CRS));
        assertTrue(isGeographic(6697, SpatialReferenceType.COMPOUND_CRS));
        assertFalse(isGeographic(5555, SpatialReferenceType.COMPOUND_CRS));
        assertFalse(isGeographic(25832, SpatialReferenceType.PROJECTED_CRS));
        assertFalse(isGeographic(0, SpatialReferenceType.COMPOUND_CRS));
        assertFalse(isGeographic(0, null));
    }

    private boolean isGeographic(int srid, SpatialReferenceType type) {
        return SpatialReference.of(srid, type, null, null, null).isGeographic();
    }
}
