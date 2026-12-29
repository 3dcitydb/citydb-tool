/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.database.util;

import org.citydb.database.srs.AxisOrder;
import org.citydb.database.srs.SpatialReference;
import org.citydb.database.srs.SpatialReferenceType;
import org.citydb.database.srs.SrsException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.sql.Connection;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class SrsHelperTest {
    private final SrsHelper helper = new SrsHelper(null) {
        @Override
        public Optional<SpatialReference> getDatabaseSrs(String schemaName, Connection connection) {
            return Optional.empty();
        }

        @Override
        protected SpatialReference getSpatialReference(int srid, String identifier, Connection connection) {
            return null;
        }

        @Override
        protected SpatialReferenceType getSpatialReferenceType(String type) {
            return null;
        }
    };

    @ParameterizedTest
    @CsvSource(delimiter = ' ', value = {
            "http://www.opengis.net/def/crs/EPSG/0/25832 25832",
            "https://www.opengis.net/def/crs/EPSG/0/25832/ 25832",
            "http://www.opengis.net/def/crs/OGC/1.3/CRS84 4326",
            "http://www.opengis.net/def/crs/OGC/0/CRS84h 4979",
            "http://www.opengis.net/def/crs-compound?1=http://www.opengis.net/def/crs/EPSG/0/25832&2=http://www.opengis.net/def/crs/EPSG/0/7837 25832",
            "http://www.opengis.net/def/crs-compound?2=http://www.opengis.net/def/crs/EPSG/0/7837&1=http://www.opengis.net/def/crs/EPSG/0/25832 25832",
            "http://www.opengis.net/gml/srs/epsg.xml#25832 25832",
            "urn:ogc:def:crs:EPSG::25832 25832",
            "urn:ogc:def:crs:EPSG:6.12:25832 25832",
            "urn:ogc:def:crs,crs:EPSG::25832,crs:EPSG::7837 25832",
            "urn:ogc:def:crs:OGC:1.3:CRS84 4326",
            "urn:ogc:def:crs:OGC:0:CRS84h 4979",
            "EPSG:25832 25832",
            "epsg:25832 25832",
            "EPSG:25832+7837 25832",
            "OGC:CRS84 4326",
            "OGC:CRS84h 4979"
    })
    void parsesIdentifier(String identifier, int srid) throws Exception {
        assertEquals(srid, helper.parseSRID(identifier));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "urn:adv:crs:ETRS89_UTM32*DE_DHHN2016_NH",
            "http://www.opengis.net/def/crs-compound?2=http://www.opengis.net/def/crs/EPSG/0/7837",
            "http://www.example.com/25832",
            "EPSG:25832+",
            "EPSG:abc",
            "OGC:25832",
            "ETRS89"
    })
    void rejectsUnsupportedIdentifier(String identifier) {
        SrsException exception = assertThrows(SrsException.class, () -> helper.parseSRID(identifier));
        assertTrue(exception.getMessage().contains("'" + identifier + "'"), exception.getMessage());
    }

    @ParameterizedTest
    @CsvSource(delimiter = ' ', value = {
            "OGC:CRS84 EAST_NORTH",
            "ogc:crs84H EAST_NORTH",
            "http://www.opengis.net/def/crs/OGC/1.3/CRS84 EAST_NORTH",
            "http://www.opengis.net/def/crs/OGC/0/CRS84h EAST_NORTH",
            "urn:ogc:def:crs:OGC:1.3:CRS84 EAST_NORTH",
            "urn:ogc:def:crs:OGC:0:CRS84h EAST_NORTH",
            "http://www.opengis.net/def/crs-compound?1=http://www.opengis.net/def/crs/OGC/1.3/CRS84&2=http://www.opengis.net/def/crs/EPSG/0/7837 EAST_NORTH",
            "EPSG:25832 EAST_NORTH",
            "EPSG:5555 EAST_NORTH",
            "EPSG:7415 EAST_NORTH",
            "EPSG:25832+7837 EAST_NORTH",
            "EPSG:900913 EAST_NORTH",
            "http://www.opengis.net/def/crs/EPSG/0/4326 NORTH_EAST",
            "EPSG:4979 NORTH_EAST",
            "EPSG:4258 NORTH_EAST",
            "EPSG:6697 NORTH_EAST",
            "EPSG:31467 NORTH_EAST",
            "urn:ogc:def:crs,crs:EPSG::31467,crs:EPSG::7837 NORTH_EAST",
            "http://www.opengis.net/def/crs-compound?2=http://www.opengis.net/def/crs/EPSG/0/7837&1=http://www.opengis.net/def/crs/EPSG/0/31467 NORTH_EAST",
            "EPSG:5513 UNKNOWN",
            "EPSG:2048 UNKNOWN",
            "EPSG:7837 UNKNOWN",
            "EPSG:4978 UNKNOWN",
            "EPSG:999999 UNKNOWN"
    })
    void returnsAxisOrder(String identifier, AxisOrder axisOrder) throws Exception {
        assertEquals(axisOrder, helper.getAxisOrder(identifier));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"EPSG:abc", "ETRS89"})
    void rejectsUnsupportedIdentifierForAxisOrder(String identifier) {
        assertThrows(SrsException.class, () -> helper.getAxisOrder(identifier));
    }
}
