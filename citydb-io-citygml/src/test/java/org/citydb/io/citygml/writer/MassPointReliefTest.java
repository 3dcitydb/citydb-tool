/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.writer;

import org.citydb.config.common.ConfigObject;
import org.citydb.core.file.input.RegularInputFile;
import org.citydb.core.file.output.RegularOutputFile;
import org.citydb.io.citygml.CityGMLAdapter;
import org.citydb.io.reader.FeatureReader;
import org.citydb.io.reader.ReadOptions;
import org.citydb.io.writer.FeatureWriter;
import org.citydb.io.writer.WriteOptions;
import org.citydb.io.writer.options.OutputFormatOptions;
import org.citydb.model.feature.Feature;
import org.citygml4j.core.model.CityGMLVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MassPointReliefTest {
    @TempDir
    private Path tempDir;

    @Test
    void reliefPointsAreWritten() throws Exception {
        CityGMLAdapter adapter = new CityGMLAdapter();
        adapter.initialize(getClass().getClassLoader());

        List<Feature> features = read(adapter, """
                <core:CityModel xmlns:core="http://www.opengis.net/citygml/3.0"
                                xmlns:dem="http://www.opengis.net/citygml/relief/3.0"
                                xmlns:gml="http://www.opengis.net/gml/3.2">
                  <core:cityObjectMember>
                    <dem:ReliefFeature gml:id="R">
                      <dem:lod>1</dem:lod>
                      <dem:reliefComponent>
                        <dem:MassPointRelief gml:id="M">
                          <dem:lod>1</dem:lod>
                          <dem:reliefPoints>
                            <gml:MultiPoint gml:id="P">
                              <gml:pointMember>
                                <gml:Point gml:id="P1"><gml:pos>1 2 3</gml:pos></gml:Point>
                              </gml:pointMember>
                            </gml:MultiPoint>
                          </dem:reliefPoints>
                        </dem:MassPointRelief>
                      </dem:reliefComponent>
                    </dem:ReliefFeature>
                  </core:cityObjectMember>
                </core:CityModel>""");
        assertEquals(1, features.size());

        String output = write(adapter, features);
        assertTrue(output.contains("<dem:reliefPoints>") && output.contains(">1.0 2.0 3.0</gml:pos>"), output);
    }

    private List<Feature> read(CityGMLAdapter adapter, String content) throws Exception {
        Path file = tempDir.resolve("input.gml");
        Files.writeString(file, content);

        List<Feature> features = Collections.synchronizedList(new ArrayList<>());
        try (FeatureReader reader = adapter.createReader(new RegularInputFile(file),
                new ReadOptions().setTempDirectory(tempDir))) {
            reader.read(features::add);
        }

        return features;
    }

    private String write(CityGMLAdapter adapter, List<Feature> features) throws Exception {
        WriteOptions options = new WriteOptions().setFormatOptions(ConfigObject.<OutputFormatOptions>of(
                new CityGMLFormatOptions().setVersion(CityGMLVersion.v3_0)));

        Path file = tempDir.resolve("output.gml");
        try (RegularOutputFile outputFile = new RegularOutputFile(file);
             FeatureWriter writer = adapter.createWriter(outputFile, options)) {
            for (Feature feature : features) {
                writer.write(feature).get();
            }
        }

        return Files.readString(file);
    }
}
