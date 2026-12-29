/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.cli.util.filter;

import org.citydb.core.version.Version;
import org.citydb.database.adapter.DatabaseAdapter;
import org.citydb.database.metadata.DatabaseMetadata;
import org.citydb.database.postgres.PostgresqlAdapter;
import org.citydb.database.srs.SpatialReference;
import org.citydb.database.srs.SpatialReferenceType;
import org.citydb.io.reader.options.BboxMode;
import org.citydb.model.common.Matrix3x4;
import org.citydb.model.feature.Feature;
import org.citydb.model.feature.FeatureType;
import org.citydb.model.geometry.Coordinate;
import org.citydb.model.geometry.Envelope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.DatabaseMetaData;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BboxPredicateTest {
    private static final String SRS_NAME = "http://www.opengis.net/def/crs/EPSG/0/6697";
    private static final Matrix3x4 SWAP_XY = Matrix3x4.ofRowMajor(0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0);

    private final DatabaseAdapter adapter = new PostgresqlAdapter();

    // the adapter can only be initialized with a database connection
    @BeforeEach
    void setUp() throws Exception {
        DatabaseMetaData metadata = (DatabaseMetaData) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{DatabaseMetaData.class},
                (proxy, called, args) -> called.getReturnType() == int.class ? 0 : null);
        Method method = PostgresqlAdapter.class.getDeclaredMethod("createGeometryAdapter", DatabaseAdapter.class);
        method.setAccessible(true);
        set("geometryAdapter", method.invoke(adapter, adapter));
        set("databaseMetadata", DatabaseMetadata.of(Version.of(5, 1, 0),
                SpatialReference.of(6697, SpatialReferenceType.COMPOUND_CRS, null, SRS_NAME, null),
                false, metadata, m -> "", List.of()));
    }

    @ParameterizedTest
    @EnumSource(BboxMode.class)
    void comparesTransformedEnvelope(BboxMode mode) throws Exception {
        BboxPredicate predicate = BboxPredicate.of(bbox(), mode, SWAP_XY, adapter);
        assertTrue(predicate.test(building(35.6, 139.7)));
        assertFalse(predicate.test(building(34.6, 135.5)));
    }

    @ParameterizedTest
    @EnumSource(BboxMode.class)
    void comparesOriginalEnvelopeWithoutTransform(BboxMode mode) throws Exception {
        BboxPredicate predicate = BboxPredicate.of(bbox(), mode, null, adapter);
        assertTrue(predicate.test(building(139.7, 35.6)));
        assertFalse(predicate.test(building(35.6, 139.7)));
    }

    @Test
    void keepsEnvelopeOfFeature() throws Exception {
        Feature feature = building(35.6, 139.7);
        assertTrue(BboxPredicate.of(bbox(), BboxMode.INTERSECTS, SWAP_XY, adapter).test(feature));

        Envelope envelope = feature.getEnvelope().orElseThrow();
        assertEquals(35.6, envelope.getLowerCorner().getX());
        assertEquals(139.7, envelope.getLowerCorner().getY());
    }

    private Envelope bbox() {
        return Envelope.of(Coordinate.of(139, 35), Coordinate.of(140, 36));
    }

    private Feature building(double x, double y) {
        return Feature.of(FeatureType.BUILDING).setEnvelope(Envelope.of(
                Coordinate.of(x, y, 0),
                Coordinate.of(x + 0.001, y + 0.001, 10)).setSrsIdentifier(SRS_NAME));
    }

    private void set(String name, Object value) throws Exception {
        Field field = DatabaseAdapter.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(adapter, value);
    }
}
