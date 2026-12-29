/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.writer;

import org.citydb.core.file.output.RegularOutputFile;
import org.citydb.io.writer.WriteOptions;
import org.citygml4j.cityjson.CityJSONContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CityJSONWriterFactoryTest {
    @TempDir
    private Path tempDir;

    @Test
    void usesDefaultPrecision() throws Exception {
        assertScale(1e-3, 1e-3, new WriteOptions(), new CityJSONFormatOptions());
    }

    @Test
    void usesHigherDefaultPrecisionForDegreesButNotForHeights() throws Exception {
        assertScale(1e-9, 1e-3, new WriteOptions().setGeographicCoordinates(true), new CityJSONFormatOptions());
    }

    @Test
    void keepsGivenPrecisionForDegrees() throws Exception {
        assertScale(1e-3, 1e-3, new WriteOptions().setGeographicCoordinates(true),
                new CityJSONFormatOptions().setVertexPrecision(3));
        assertScale(1e-7, 1e-7, new WriteOptions().setGeographicCoordinates(true),
                new CityJSONFormatOptions().setVertexPrecision(7));
    }

    private void assertScale(double vertex, double height, WriteOptions options, CityJSONFormatOptions formatOptions) throws Exception {
        Path file = tempDir.resolve("output.jsonl");
        CityJSONWriterFactory.newInstance(CityJSONContext.newInstance(), options, formatOptions)
                .createWriter(new RegularOutputFile(file))
                .close();

        JsonNode scale = JsonMapper.builder().build().readTree(Files.readString(file)).path("transform").path("scale");
        assertEquals(vertex, scale.get(0).asDouble());
        assertEquals(vertex, scale.get(1).asDouble());
        assertEquals(height, scale.get(2).asDouble());
    }
}
