/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.writer;

import org.citydb.config.common.ConfigObject;
import org.citydb.core.file.output.RegularOutputFile;
import org.citydb.io.citygml.CityJSONAdapter;
import org.citydb.io.writer.FeatureWriter;
import org.citydb.io.writer.WriteOptions;
import org.citydb.io.writer.options.OutputFormatOptions;
import org.citydb.model.common.Name;
import org.citydb.model.common.Namespaces;
import org.citydb.model.feature.Feature;
import org.citydb.model.geometry.ImplicitGeometry;
import org.citydb.model.geometry.LinearRing;
import org.citydb.model.geometry.MultiSurface;
import org.citydb.model.geometry.Polygon;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CityJSONWriterTest {
    @TempDir
    private Path tempDir;

    @Test
    void writesReferenceSystemWithoutEnvelope() throws Exception {
        Feature building = Feature.of(Name.of("Building", Namespaces.BUILDING)).setObjectId("b");
        for (boolean jsonLines : List.of(true, false)) {
            for (List<Feature> features : List.of(List.<Feature>of(), List.of(building))) {
                String referenceSystem = write(new CityJSONFormatOptions().setJsonLines(jsonLines), features)
                        .path("metadata").path("referenceSystem").asString();
                assertEquals("EPSG/0/25832", referenceSystem.replaceFirst(".*/def/crs/", ""));
            }
        }
    }

    @Test
    void writesTemplatesWithSupportedLod() throws Exception {
        assertEquals("3", writeTemplate("4"));
        assertEquals("3.3", writeTemplate("3.3"));
        assertEquals("2", writeTemplate("2"));
    }

    private String writeTemplate(String lod) throws Exception {
        MultiSurface geometry = MultiSurface.of(Polygon.of(LinearRing.of(
                List.of(0d, 0d, 0d, 1d, 0d, 0d, 1d, 1d, 0d, 0d, 0d, 0d), 3)));
        geometry.setObjectId("template");
        return write(new CityJSONFormatOptions().addGlobalTemplate(ImplicitGeometry.of(geometry), lod), List.of())
                .path("geometry-templates").path("templates").path(0).path("lod").asString();
    }

    private JsonNode write(CityJSONFormatOptions formatOptions, List<Feature> features) throws Exception {
        CityJSONAdapter adapter = new CityJSONAdapter();
        adapter.initialize(getClass().getClassLoader());
        WriteOptions options = new WriteOptions()
                .setSrsName("http://www.opengis.net/def/crs/EPSG/0/25832")
                .setFormatOptions(ConfigObject.<OutputFormatOptions>of(formatOptions));

        Path file = tempDir.resolve("output.json");
        try (RegularOutputFile outputFile = new RegularOutputFile(file);
             FeatureWriter writer = adapter.createWriter(outputFile, options)) {
            for (Feature feature : features) {
                writer.write(feature).get();
            }
        }

        return JsonMapper.builder().build().readTree(Files.readAllLines(file).get(0));
    }
}
